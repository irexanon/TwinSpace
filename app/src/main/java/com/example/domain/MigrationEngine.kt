package com.example.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Manual, confirmed, resumable migration from the legacy `/data/adb/twinspace/containers` vault
 * to the probed CE/DE/EXT vault locations.
 *
 * SAFETY:
 * - Never runs automatically.
 * - Copies to `.part` → verifies file count, total bytes, and SHA-256 hash → atomically renames.
 * - Always keeps the legacy `/data/adb/twinspace` vault intact until the user explicitly confirms removal.
 */
class MigrationEngine(
    private val fs: FileSystem,
    private val paths: VaultPaths,
    private val globalLock: Mutex,
    private val journalStore: JournalStore,
    private val metadataStore: MetadataStore,
    private val recoveryEngine: RecoveryEngine,
    private val probeGateProvider: () -> ProbeGateState,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val crashHook: (stage: String) -> Unit = {}
) {

    fun detectLegacyVault(): Boolean {
        val st = fs.lstat(paths.legacyVault)
        if (!st.isDir) return false
        val entries = fs.listDir(paths.legacyVault) ?: return false
        return entries.any { it.kind == FileSystem.EntryKind.DIR && Validators.isValidPackageName(it.name) }
    }

    fun readState(): MigrationState {
        val legacyPresent = detectLegacyVault()
        val raw = fs.readFileNoFollow(paths.migrationStateFile(), maxBytes = 128 * 1024)
            ?: return MigrationState(legacyVaultPresent = legacyPresent)
        val obj = SimpleJson.parseObject(raw.decodeToString())
            ?: return MigrationState(legacyVaultPresent = legacyPresent)
        val items = obj.optObjectList("items").map { m ->
            MigrationItemState(
                packageName = m.optString("packageName"),
                slotId = m.optString("slotId"),
                slotName = m.optString("slotName"),
                isCompleted = m.optBoolean("isCompleted", false),
                verifiedFileCount = m.optInt("verifiedFileCount", 0),
                verifiedBytes = m.optLong("verifiedBytes", 0L),
                verifiedHash = m.optString("verifiedHash")
            )
        }
        return MigrationState(
            inProgress = obj.optBoolean("inProgress", false),
            completed = obj.optBoolean("completed", false),
            legacyVaultPresent = legacyPresent,
            legacyRemovedByUser = obj.optBoolean("legacyRemovedByUser", false),
            items = items,
            lastError = obj.optString("lastError")
        )
    }

    private fun writeState(state: MigrationState) {
        fs.mkdirsNoFollow(paths.ceVault, 0b111_000_000)
        val map = linkedMapOf<String, Any?>(
            "inProgress" to state.inProgress,
            "completed" to state.completed,
            "legacyRemovedByUser" to state.legacyRemovedByUser,
            "lastError" to state.lastError,
            "items" to state.items.map { item ->
                linkedMapOf<String, Any?>(
                    "packageName" to item.packageName,
                    "slotId" to item.slotId,
                    "slotName" to item.slotName,
                    "isCompleted" to item.isCompleted,
                    "verifiedFileCount" to item.verifiedFileCount,
                    "verifiedBytes" to item.verifiedBytes,
                    "verifiedHash" to item.verifiedHash
                )
            }
        )
        fs.writeFileAtomic(paths.migrationStateFile(), SimpleJson.stringify(map).toByteArray(Charsets.UTF_8), 0b110_000_000)
    }

    suspend fun runManualMigration(
        onProgress: (VaultProgress) -> Unit = {}
    ): EngineResult<MigrationState> = globalLock.withLock {
        val gate = probeGateProvider()
        gate.blockReason()?.let { reason ->
            return@withLock EngineResult.Err("Migration blocked", reason, "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        if (!detectLegacyVault()) {
            return@withLock EngineResult.Err(
                title = "No old vault found",
                detail = "There is no legacy /data/adb/twinspace vault to migrate.",
                nextStep = "You can start adding apps directly."
            )
        }

        val currentState = readState()
        val doneKeys = currentState.items.filter { it.isCompleted }.map { "${it.packageName}:${it.slotId}" }.toMutableSet()
        val items = currentState.items.toMutableList()

        val legacyPkgs = fs.listDir(paths.legacyVault)
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidPackageName(it.name) }
            ?.map { it.name }
            ?.sorted() ?: emptyList()

        val pendingWork = mutableListOf<Triple<String, String, Map<String, Any?>>>()
        val parsedMetas = mutableMapOf<String, Pair<String, List<Map<String, Any?>>>>()

        for (pkg in legacyPkgs) {
            val rawMeta = fs.readFileNoFollow(paths.legacyMetaFile(pkg)) ?: continue
            val obj = SimpleJson.parseObject(rawMeta.decodeToString()) ?: continue
            val activeId = obj.optString("activeSlotId").takeIf { Validators.isValidSlotId(it) } ?: continue
            val slotObjs = obj.optObjectList("slots")
            parsedMetas[pkg] = activeId to slotObjs
            for (s in slotObjs) {
                val sid = s.optString("id")
                if (!Validators.isValidSlotId(sid)) continue
                pendingWork += Triple(pkg, sid, s)
            }
        }

        var processed = 0
        val total = pendingWork.size.coerceAtLeast(1)
        writeState(currentState.copy(inProgress = true, lastError = ""))

        for ((pkg, slotId, sObj) in pendingWork) {
            processed++
            val slotName = Validators.sanitizeDisplayName(sObj.optString("name"), slotId)
            val key = "$pkg:$slotId"
            if (key in doneKeys) {
                onProgress(VaultProgress("Already verified $slotName ($pkg)", processed, total))
                continue
            }

            val (activeId, _) = parsedMetas[pkg]!!
            val isActive = slotId == activeId

            if (!isActive) {
                val legacySlotDir = paths.legacySlotDir(pkg, slotId)
                val legacyCe = "$legacySlotDir/ce"
                val legacyDe = "$legacySlotDir/de"
                val legacyExt = "$legacySlotDir/ext"

                val migJournalRc = journalStore.write(
                    JournalEntry(
                        opId = UUID.randomUUID().toString().replace("-", "").take(12),
                        operation = JournalOperation.MIGRATE,
                        packageName = pkg,
                        toSlotId = slotId,
                        phase = "COPYING",
                        wasEnabledBefore = false,
                        swapExt = gate.canIsolateExternal && fs.lstat(legacyExt).isDir,
                        startedAtMs = clockMs()
                    )
                )
                if (migJournalRc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err(
                        "Could not save recovery record",
                        fs.errnoName(migJournalRc),
                        "Migration paused safely. Old vault is untouched.",
                        migJournalRc
                    )
                }

                var verifiedFiles = 0
                var verifiedBytes = 0L
                var verifiedHash = ""

                try {
                    if (fs.lstat(legacyCe).isDir) {
                        val cePart = paths.slotCePart(pkg, slotId)
                        val ceFinal = paths.slotCe(pkg, slotId)
                        if (!fs.lstat(ceFinal).exists) {
                            onProgress(VaultProgress("Migrating $pkg · $slotName…", processed, total))
                            val (sc, sb) = TreeOps.countFilesAndBytes(fs, legacyCe)
                            val srcHash = TreeOps.computeTreeSha256(fs, legacyCe)
                            TreeOps.copyTreeNoFollow(fs, legacyCe, cePart).getOrThrow()
                            crashHook("MIGRATE_CE_COPIED")
                            val (dc, db) = TreeOps.countFilesAndBytes(fs, cePart)
                            val dstHash = TreeOps.computeTreeSha256(fs, cePart)
                            check(sc == dc && sb == db && srcHash == dstHash) {
                                "CE verification failed for $pkg/$slotId"
                            }
                            crashHook("MIGRATE_CE_VERIFIED")
                            fs.mkdirsNoFollow(paths.slotsDirCe(pkg))
                            val rc = moveNoReplace(cePart, ceFinal)
                            check(rc == FileSystem.ERR_OK) { "CE rename failed: ${fs.errnoName(rc)}" }
                            fs.fsyncDir(paths.slotsDirCe(pkg))
                            verifiedFiles += dc
                            verifiedBytes += db
                            verifiedHash = dstHash
                        }
                    }

                    if (fs.lstat(legacyDe).isDir) {
                        val dePart = paths.slotDePart(pkg, slotId)
                        val deFinal = paths.slotDe(pkg, slotId)
                        if (!fs.lstat(deFinal).exists) {
                            val (sc, sb) = TreeOps.countFilesAndBytes(fs, legacyDe)
                            val srcHash = TreeOps.computeTreeSha256(fs, legacyDe)
                            TreeOps.copyTreeNoFollow(fs, legacyDe, dePart).getOrThrow()
                            val (dc, db) = TreeOps.countFilesAndBytes(fs, dePart)
                            val dstHash = TreeOps.computeTreeSha256(fs, dePart)
                            check(sc == dc && sb == db && srcHash == dstHash) {
                                "DE verification failed for $pkg/$slotId"
                            }
                            fs.mkdirsNoFollow(paths.slotsDirDe(pkg))
                            val rc = moveNoReplace(dePart, deFinal)
                            check(rc == FileSystem.ERR_OK) { "DE rename failed: ${fs.errnoName(rc)}" }
                            fs.fsyncDir(paths.slotsDirDe(pkg))
                            verifiedFiles += dc
                            verifiedBytes += db
                        }
                    }

                    if (gate.canIsolateExternal && fs.lstat(legacyExt).isDir) {
                        val extPart = paths.slotExtPart(pkg, slotId)
                        val extFinal = paths.slotExt(pkg, slotId)
                        if (!fs.lstat(extFinal).exists) {
                            val (sc, sb) = TreeOps.countFilesAndBytes(fs, legacyExt)
                            TreeOps.copyTreeNoFollow(fs, legacyExt, extPart).getOrThrow()
                            val (dc, db) = TreeOps.countFilesAndBytes(fs, extPart)
                            check(sc == dc && sb == db) { "EXT verification failed for $pkg/$slotId" }
                            fs.mkdirsNoFollow(paths.slotsDirExt(pkg))
                            val rc = moveNoReplace(extPart, extFinal)
                            check(rc == FileSystem.ERR_OK) { "EXT rename failed: ${fs.errnoName(rc)}" }
                            fs.fsyncDir(paths.slotsDirExt(pkg))
                            verifiedFiles += dc
                            verifiedBytes += db
                        }
                    }

                    val clearRc = journalStore.clear()
                    if (clearRc != FileSystem.ERR_OK) {
                        return@withLock EngineResult.Err(
                            "Could not clear recovery record",
                            fs.errnoName(clearRc),
                            "Run Recovery in Settings → Diagnostics before resuming migration.",
                            clearRc
                        )
                    }
                    val doneItem = MigrationItemState(pkg, slotId, slotName, true, verifiedFiles, verifiedBytes, verifiedHash)
                    items.removeAll { it.packageName == pkg && it.slotId == slotId }
                    items += doneItem
                    doneKeys += key
                    writeState(MigrationState(inProgress = true, completed = false, legacyVaultPresent = true, items = items))
                } catch (sc: SimulatedCrashException) {
                    throw sc
                } catch (t: Throwable) {
                    val partPaths = listOf(
                        paths.slotCePart(pkg, slotId),
                        paths.slotDePart(pkg, slotId),
                        paths.slotExtPart(pkg, slotId)
                    )
                    partPaths.forEach { if (fs.lstat(it).exists) TreeOps.purgeTrashOrPart(fs, it, paths) }
                    if (partPaths.none { fs.lstat(it).exists }) {
                        journalStore.clear()
                    }
                    val errState = MigrationState(
                        inProgress = false,
                        completed = false,
                        legacyVaultPresent = true,
                        items = items,
                        lastError = t.message ?: "Migration failed"
                    )
                    writeState(errState)
                    return@withLock EngineResult.Err(
                        title = "Migration paused",
                        detail = t.message ?: "Verification failed for $pkg.",
                        nextStep = "The old vault is untouched. You can safely retry migration."
                    )
                }
            } else {
                val doneItem = MigrationItemState(pkg, slotId, slotName, true, 0, 0L, "active-live")
                items.removeAll { it.packageName == pkg && it.slotId == slotId }
                items += doneItem
                doneKeys += key
            }
        }

        // Write new atomic metadata for every migrated app (do not overwrite existing v2 metadata).
        for ((pkg, pair) in parsedMetas) {
            if (metadataStore.read(pkg) != null) continue
            val (activeId, slotObjs) = pair
            val uid = fs.getPackageUid(pkg)
            val slots = slotObjs.mapNotNull { s ->
                val sid = s.optString("id").takeIf { Validators.isValidSlotId(it) } ?: return@mapNotNull null
                val isActive = sid == activeId
                AccountSlot(
                    id = sid,
                    name = Validators.sanitizeDisplayName(s.optString("name"), sid),
                    colorKey = AccountColor.BLUE.key,
                    isActive = isActive,
                    includeExternal = s.optBoolean("includeExternal", false) && gate.canIsolateExternal,
                    lastKnownUid = if (uid > 10000) uid else -1,
                    ceInode = if (isActive) fs.lstat(paths.liveCe(pkg)).toInode() else fs.lstat(paths.slotCe(pkg, sid)).toInode(),
                    deInode = if (isActive) fs.lstat(paths.liveDe(pkg)).toInode() else fs.lstat(paths.slotDe(pkg, sid)).toInode(),
                    createdAtMs = s.optLong("createdAtMs", clockMs()),
                    lastUsedAtMs = s.optLong("lastUsedAtMs", clockMs())
                )
            }
            if (slots.isNotEmpty()) {
                val metaRc = metadataStore.write(
                    AppMetadata(
                        packageName = pkg,
                        activeSlotId = activeId,
                        includeExternalByDefault = slots.any { it.includeExternal },
                        slots = slots
                    )
                )
                if (metaRc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err(
                        "Could not save migrated metadata",
                        fs.errnoName(metaRc),
                        "Old vault is untouched. Retry migration after checking storage.",
                        metaRc
                    )
                }
            }
        }
        crashHook("MIGRATE_META_WRITTEN")

        val finalState = MigrationState(
            inProgress = false,
            completed = true,
            legacyVaultPresent = true,
            legacyRemovedByUser = false,
            items = items
        )
        writeState(finalState)
        EngineResult.Ok(finalState)
    }

    private fun moveNoReplace(src: String, dst: String): Int {
        if (fs.lstat(dst).exists) return FileSystem.ERR_EEXIST
        val rc = fs.renameAt2(src, dst, FileSystem.RENAME_NOREPLACE)
        if (rc == FileSystem.ERR_ENOSYS || rc == FileSystem.ERR_EINVAL) {
            return fs.renamePlain(src, dst)
        }
        return rc
    }
}
