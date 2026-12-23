package com.example.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Duplicates an account into a new slot using `.part` staging:
 * 1. Check free space (source bytes * 1.15 + 32 MB margin)
 * 2. Copy CE, DE, (optional EXT) with real progress and cooperative cancel
 * 3. Verify file count, total bytes, and SHA-256 tree hash match source
 * 4. Atomically rename `.part` → final slot dir (`RENAME_NOREPLACE`)
 * 5. Save metadata atomically and clear journal
 *
 * This is the only everyday copy operation in TwinSpace.
 */
class DuplicateEngine(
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
    suspend fun duplicateAccount(
        packageName: String,
        sourceSlotId: String,
        newName: String,
        colorKey: String,
        includeExternal: Boolean,
        isCancelled: () -> Boolean = { false },
        onProgress: (VaultProgress) -> Unit = {}
    ): EngineResult<AccountSlot> = globalLock.withLock {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick a valid app.") }
        val srcId = runCatching { Validators.validateSlotId(sourceSlotId) }
            .getOrElse { return@withLock EngineResult.Err("Invalid account", it.message.orEmpty(), "Refresh the list.") }

        val gate = probeGateProvider()
        if (!gate.canMutateAccounts) {
            return@withLock EngineResult.Err("Duplicate blocked", gate.blockReason().orEmpty(), "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock EngineResult.Err("App not found", "$safePkg metadata is missing.", "Refresh the list.")
        gate.blockReasonFor(meta.switchMode)?.let { reason ->
            return@withLock EngineResult.Err("Duplicate blocked", reason, "Run the compatibility check first.")
        }
        val srcSlot = meta.slots.firstOrNull { it.id == srcId }
            ?: return@withLock EngineResult.Err("Account not found", "Source account no longer exists.", "Refresh the list.")

        val isBind = meta.switchMode == SwitchEngineMode.BIND_MOUNT
        if (isBind && srcId == "main" && meta.activeSlotId != "main") {
            return@withLock EngineResult.Err(
                "Switch to Main first",
                "Main is currently hidden beneath the active account mount.",
                "Switch to Main before duplicating Main."
            )
        }
        val isSourceActive = meta.activeSlotId == srcId
        val allowExt = includeExternal && gate.canIsolateExternalFor(meta.switchMode)
        val srcCe = paths.cePathForSlot(meta, srcId)
        val srcDe = paths.dePathForSlot(meta, srcId)
        val srcExt = paths.extPathForSlot(meta, srcId)

        val ceSrcStat = fs.lstat(srcCe)
        val deSrcStat = fs.lstat(srcDe)
        val extSrcStat = if (allowExt) fs.lstat(srcExt) else FileSystem.Stat(FileSystem.ERR_ENOENT)
        if (ceSrcStat.isSymlink || deSrcStat.isSymlink || extSrcStat.isSymlink) {
            return@withLock EngineResult.Err(
                "Unsafe folder link",
                "Detected a symlink in source account folders.",
                "Duplicate stopped to protect your data."
            )
        }

        val ceSrcExists = ceSrcStat.isDir
        val deSrcExists = deSrcStat.isDir
        val extSrcExists = allowExt && extSrcStat.isDir

        val newSlotId = "slot_" + UUID.randomUUID().toString().replace("-", "").lowercase().take(10)
        val partRoot = if (isBind) paths.bindSlotPartRoot(safePkg, newSlotId) else null
        val finalRoot = if (isBind) paths.bindSlotRoot(safePkg, newSlotId) else null
        val cePart = if (isBind) paths.bindSlotCePart(safePkg, newSlotId) else paths.slotCePart(safePkg, newSlotId)
        val dePart = if (isBind) paths.bindSlotDePart(safePkg, newSlotId) else paths.slotDePart(safePkg, newSlotId)
        val extPart = if (isBind) paths.bindSlotExtPart(safePkg, newSlotId) else paths.slotExtPart(safePkg, newSlotId)
        val ceFinal = if (isBind) paths.bindSlotCe(safePkg, newSlotId) else paths.slotCe(safePkg, newSlotId)
        val deFinal = if (isBind) paths.bindSlotDe(safePkg, newSlotId) else paths.slotDe(safePkg, newSlotId)
        val extFinal = if (isBind) paths.bindSlotExt(safePkg, newSlotId) else paths.slotExt(safePkg, newSlotId)

        // Never overwrite an existing final directory.
        if ((finalRoot != null && fs.lstat(finalRoot).exists) ||
            fs.lstat(ceFinal).exists ||
            fs.lstat(deFinal).exists ||
            fs.lstat(extFinal).exists
        ) {
            return@withLock EngineResult.Err("Destination exists", "Unexpected slot collision.", "Try again.")
        }

        val wasEnabledBefore = if (isSourceActive) fs.isPackageEnabled(safePkg) else false

        // Write WAL BEFORE disabling target package or creating any staging folders.
        val journal = JournalEntry(
            opId = UUID.randomUUID().toString().replace("-", "").take(12),
            operation = JournalOperation.DUPLICATE,
            packageName = safePkg,
            fromSlotId = srcId,
            toSlotId = newSlotId,
            phase = "COPYING",
            wasEnabledBefore = wasEnabledBefore,
            swapExt = extSrcExists,
            switchMode = meta.switchMode,
            startedAtMs = clockMs()
        )
        val jRc = journalStore.write(journal)
        if (jRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not save recovery record",
                fs.errnoName(jRc),
                "Duplicate stopped safely. No data was modified.",
                jRc
            )
        }
        crashHook("DUPLICATE_JOURNALED")

        if (isSourceActive) {
            if (wasEnabledBefore) fs.disablePackage(safePkg)
            fs.forceStopPackage(safePkg)
        }

        if (isBind && partRoot != null) {
            val travRc = metadataStore.ensureBindTraversalDirs(safePkg)
            if (travRc != FileSystem.ERR_OK) {
                if (isSourceActive && wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
                return@withLock EngineResult.Err(
                    "Could not prepare vault folder",
                    fs.errnoName(travRc),
                    "Duplicate stopped safely.",
                    travRc
                )
            }
            val pRc = fs.mkdirsNoFollow(partRoot, 0b111_001_001)
            if (pRc != FileSystem.ERR_OK && !fs.lstat(partRoot).isDir) {
                if (isSourceActive && wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
                return@withLock EngineResult.Err(
                    "Could not prepare staging folder",
                    fs.errnoName(pRc),
                    "Duplicate stopped safely.",
                    pRc
                )
            }
        }

        fun cleanupPartsAndCheckAllClean(): Boolean {
            if (fs.lstat(cePart).exists) TreeOps.purgeTrashOrPart(fs, cePart, paths)
            if (fs.lstat(dePart).exists) TreeOps.purgeTrashOrPart(fs, dePart, paths)
            if (fs.lstat(extPart).exists) TreeOps.purgeTrashOrPart(fs, extPart, paths)
            if (partRoot != null && fs.lstat(partRoot).exists) TreeOps.purgeTrashOrPart(fs, partRoot, paths)
            return !fs.lstat(cePart).exists &&
                !fs.lstat(dePart).exists &&
                !fs.lstat(extPart).exists &&
                (partRoot == null || !fs.lstat(partRoot).exists) &&
                !fs.lstat(ceFinal).exists &&
                !fs.lstat(deFinal).exists &&
                !fs.lstat(extFinal).exists
        }

        try {
            // Preflight free space check (with package stopped if active).
            val (ceFiles, ceBytes) = if (ceSrcExists) TreeOps.countFilesAndBytes(fs, srcCe, excludeTopLevelCaches = true) else (0 to 0L)
            val (deFiles, deBytes) = if (deSrcExists) TreeOps.countFilesAndBytes(fs, srcDe, excludeTopLevelCaches = true) else (0 to 0L)
            val (extFiles, extBytes) = if (extSrcExists) TreeOps.countFilesAndBytes(fs, srcExt, excludeTopLevelCaches = true) else (0 to 0L)

            val totalFiles = ceFiles + deFiles + extFiles
            val totalBytes = ceBytes + deBytes + extBytes
            val requiredBytes = (totalBytes * 115L / 100L) + (32L * 1024L * 1024L)
            val statFs = fs.statFs(if (isBind) paths.bindVault else paths.ceVault)
            if (statFs.errno == FileSystem.ERR_OK && statFs.freeBytes < requiredBytes) {
                cleanupPartsAndCheckAllClean()
                if (isSourceActive && wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
                val freeMb = statFs.freeBytes / (1024L * 1024L)
                val needMb = requiredBytes / (1024L * 1024L)
                return@withLock EngineResult.Err(
                    title = "Not enough storage",
                    detail = "Need about ${needMb} MB free, but only ${freeMb} MB is available.",
                    nextStep = "Free up space and try duplicating again.",
                    errno = FileSystem.ERR_ENOSPC
                )
            }

            var copiedFilesBase = 0
            var copiedBytesBase = 0L

            fun checkCancel() {
                if (isCancelled()) throw CancellationException("Duplicate cancelled by user")
            }

            if (ceSrcExists) {
                onProgress(VaultProgress("Copying app data…", copiedFilesBase, totalFiles, copiedBytesBase, totalBytes))
                val res = TreeOps.copyTreeNoFollow(
                    fs, srcCe, cePart,
                    excludeTopLevelCaches = true,
                    onProgress = { f, b ->
                        onProgress(VaultProgress("Copying app data…", copiedFilesBase + f, totalFiles, copiedBytesBase + b, totalBytes))
                    },
                    checkCancelled = ::checkCancel
                )
                val (f, b) = res.getOrThrow()
                copiedFilesBase += f
                copiedBytesBase += b
            }
            crashHook("DUPLICATE_CE_COPIED")

            if (deSrcExists) {
                onProgress(VaultProgress("Copying protected data…", copiedFilesBase, totalFiles, copiedBytesBase, totalBytes))
                val res = TreeOps.copyTreeNoFollow(
                    fs, srcDe, dePart,
                    excludeTopLevelCaches = true,
                    onProgress = { f, b ->
                        onProgress(VaultProgress("Copying protected data…", copiedFilesBase + f, totalFiles, copiedBytesBase + b, totalBytes))
                    },
                    checkCancelled = ::checkCancel
                )
                val (f, b) = res.getOrThrow()
                copiedFilesBase += f
                copiedBytesBase += b
            }
            crashHook("DUPLICATE_DE_COPIED")

            if (extSrcExists) {
                onProgress(VaultProgress("Copying external files…", copiedFilesBase, totalFiles, copiedBytesBase, totalBytes))
                val res = TreeOps.copyTreeNoFollow(
                    fs, srcExt, extPart,
                    excludeTopLevelCaches = true,
                    onProgress = { f, b ->
                        onProgress(VaultProgress("Copying external files…", copiedFilesBase + f, totalFiles, copiedBytesBase + b, totalBytes))
                    },
                    checkCancelled = ::checkCancel
                )
                res.getOrThrow()
            }

            onProgress(VaultProgress("Verifying copy…", totalFiles, totalFiles, totalBytes, totalBytes))
            if (ceSrcExists) {
                val (pf, pb) = TreeOps.countFilesAndBytes(fs, cePart)
                check(pf == ceFiles && pb == ceBytes) { "CE copy size mismatch ($pf/$pb vs $ceFiles/$ceBytes)" }
                check(TreeOps.computeTreeSha256(fs, srcCe, true) == TreeOps.computeTreeSha256(fs, cePart)) {
                    "CE copy hash verification failed"
                }
            }
            if (deSrcExists) {
                val (pf, pb) = TreeOps.countFilesAndBytes(fs, dePart)
                check(pf == deFiles && pb == deBytes) { "DE copy size mismatch ($pf/$pb vs $deFiles/$deBytes)" }
                check(TreeOps.computeTreeSha256(fs, srcDe, true) == TreeOps.computeTreeSha256(fs, dePart)) {
                    "DE copy hash verification failed"
                }
            }
            if (extSrcExists) {
                val (pf, pb) = TreeOps.countFilesAndBytes(fs, extPart)
                check(pf == extFiles && pb == extBytes) { "External copy size mismatch ($pf/$pb vs $extFiles/$extBytes)" }
            }
            crashHook("DUPLICATE_VERIFIED")

            if (isBind && finalRoot != null) {
                val mkRootRc = fs.mkdirSingle(finalRoot, 0b111_001_001)
                check(mkRootRc == FileSystem.ERR_OK || fs.lstat(finalRoot).isDir) {
                    "Create bind slot root failed: ${fs.errnoName(mkRootRc)}"
                }
                fs.lchownNoFollow(finalRoot, 0, 0)
                fs.chmodNoFollow(finalRoot, 0b111_001_001)
            }

            if (ceSrcExists) {
                val parent = if (isBind) finalRoot!! else paths.slotsDirCe(safePkg)
                if (!isBind) fs.mkdirsNoFollow(parent)
                val rc = moveNoReplace(cePart, ceFinal)
                check(rc == FileSystem.ERR_OK) { "Finalize CE rename failed: ${fs.errnoName(rc)}" }
                fs.fsyncDir(parent)
            }
            if (deSrcExists) {
                val parent = if (isBind) finalRoot!! else paths.slotsDirDe(safePkg)
                if (!isBind) fs.mkdirsNoFollow(parent)
                val rc = moveNoReplace(dePart, deFinal)
                check(rc == FileSystem.ERR_OK) { "Finalize DE rename failed: ${fs.errnoName(rc)}" }
                fs.fsyncDir(parent)
            }
            if (extSrcExists) {
                val parent = if (isBind) finalRoot!! else paths.slotsDirExt(safePkg)
                if (!isBind) fs.mkdirsNoFollow(parent)
                val rc = moveNoReplace(extPart, extFinal)
                check(rc == FileSystem.ERR_OK) { "Finalize EXT rename failed: ${fs.errnoName(rc)}" }
                fs.fsyncDir(parent)
            }
            if (isBind && partRoot != null && fs.lstat(partRoot).exists) {
                TreeOps.purgeTrashOrPart(fs, partRoot, paths)
                fs.fsyncDir(paths.bindSlotsDir(safePkg))
            }
            crashHook("DUPLICATE_RENAMED")

            val now = clockMs()
            val newSlot = AccountSlot(
                id = newSlotId,
                name = Validators.sanitizeDisplayName(newName, "${srcSlot.name} Copy"),
                colorKey = AccountColor.fromKey(colorKey).key,
                isActive = false,
                includeExternal = allowExt,
                lastKnownUid = srcSlot.lastKnownUid,
                lastCeContext = srcSlot.lastCeContext,
                lastDeContext = srcSlot.lastDeContext,
                lastExtContext = if (allowExt) srcSlot.lastExtContext else "",
                ceInode = fs.lstat(ceFinal).toInode(),
                deInode = fs.lstat(deFinal).toInode(),
                extInode = if (extSrcExists) fs.lstat(extFinal).toInode() else null,
                cachedSizeBytes = totalBytes,
                createdAtMs = now,
                lastUsedAtMs = now
            )
            val metaRc = metadataStore.write(meta.copy(slots = meta.slots + newSlot))
            if (metaRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not save account state",
                    fs.errnoName(metaRc),
                    "Run Recovery in Settings → Diagnostics.",
                    metaRc
                )
            }
            if (isSourceActive && wasEnabledBefore) fs.enablePackage(safePkg)
            val clearRc = journalStore.clear()
            if (clearRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not clear recovery record",
                    fs.errnoName(clearRc),
                    "Duplicate finished; run Recovery in Diagnostics to finish cleanup.",
                    clearRc
                )
            }
            EngineResult.Ok(newSlot)
        } catch (ce: CancellationException) {
            if (cleanupPartsAndCheckAllClean()) {
                if (isSourceActive && wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
            }
            throw ce
        } catch (sc: SimulatedCrashException) {
            throw sc
        } catch (t: Throwable) {
            if (cleanupPartsAndCheckAllClean()) {
                if (isSourceActive && wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
            }
            EngineResult.Err(
                title = "Duplicate failed",
                detail = t.message ?: "Could not copy account data.",
                nextStep = "No existing account was changed."
            )
        }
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
