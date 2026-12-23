package com.example.domain

/**
 * Atomic metadata store (`temp -> fsync -> rename -> fsync dir`) with
 * folder-based reconstruction when metadata is missing or corrupted.
 */
class MetadataStore(
    private val fs: FileSystem,
    private val paths: VaultPaths
) {

    fun listManagedPackages(): List<String> {
        val appsRoot = "${paths.ceVault}/apps"
        val entries = fs.listDir(appsRoot) ?: return emptyList()
        return entries
            .filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidPackageName(it.name) }
            .map { it.name }
            .sorted()
    }

    fun read(pkg: String): AppMetadata? {
        val safePkg = Validators.validatePackageName(pkg)
        val raw = fs.readFileNoFollow(paths.metaFile(safePkg), maxBytes = 256 * 1024) ?: return null
        val obj = SimpleJson.parseObject(raw.decodeToString()) ?: return null
        return parseAppMetadata(safePkg, obj)
    }

    fun readOrRebuild(pkg: String): AppMetadata? {
        val safePkg = Validators.validatePackageName(pkg)
        read(safePkg)?.let { return it }
        val rebuilt = rebuildFromFolders(safePkg) ?: return null
        write(rebuilt)
        return rebuilt
    }

    fun write(meta: AppMetadata): Int {
        val safePkg = Validators.validatePackageName(meta.packageName)
        val dir = paths.appDirCe(safePkg)
        val mkRc = fs.mkdirsNoFollow(paths.slotsDirCe(safePkg), 0b111_000_000)
        if (mkRc != FileSystem.ERR_OK) return mkRc

        val json = linkedMapOf<String, Any?>(
            "version" to meta.version,
            "packageName" to safePkg,
            "activeSlotId" to meta.activeSlotId,
            "includeExternalByDefault" to meta.includeExternalByDefault,
            "slots" to meta.slots.map { slot ->
                linkedMapOf<String, Any?>(
                    "id" to slot.id,
                    "name" to slot.name,
                    "colorKey" to slot.colorKey,
                    "includeExternal" to slot.includeExternal,
                    "lastKnownUid" to slot.lastKnownUid,
                    "lastCeContext" to slot.lastCeContext,
                    "lastDeContext" to slot.lastDeContext,
                    "lastExtContext" to slot.lastExtContext,
                    "ceInode" to slot.ceInode?.let { mapOf("dev" to it.dev, "ino" to it.ino) },
                    "deInode" to slot.deInode?.let { mapOf("dev" to it.dev, "ino" to it.ino) },
                    "extInode" to slot.extInode?.let { mapOf("dev" to it.dev, "ino" to it.ino) },
                    "cachedSizeBytes" to slot.cachedSizeBytes,
                    "createdAtMs" to slot.createdAtMs,
                    "lastUsedAtMs" to slot.lastUsedAtMs
                )
            }
        )
        val bytes = SimpleJson.stringify(json).toByteArray(Charsets.UTF_8)
        val rc = fs.writeFileAtomic(paths.metaFile(safePkg), bytes, 0b110_000_000)
        if (rc == FileSystem.ERR_OK) {
            fs.fsyncDir(dir)
        }
        return rc
    }

    /**
     * Reconstructs [AppMetadata] from the folders on disk when `meta.json` is missing/corrupt.
     * Any parked slot folder present under `slots/` becomes a parked account; if `main` is not
     * parked and live app data exists, `main` becomes active (otherwise the first missing slot).
     */
    fun rebuildFromFolders(pkg: String): AppMetadata? {
        val safePkg = Validators.validatePackageName(pkg)
        val appDirExists = fs.lstat(paths.appDirCe(safePkg)).isDir
        val ceSlots = fs.listDir(paths.slotsDirCe(safePkg))
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidSlotId(it.name) }
            ?.map { it.name } ?: emptyList()
        val deSlots = fs.listDir(paths.slotsDirDe(safePkg))
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidSlotId(it.name) }
            ?.map { it.name } ?: emptyList()
        val extSlots = fs.listDir(paths.slotsDirExt(safePkg))
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidSlotId(it.name) }
            ?.map { it.name } ?: emptyList()

        val allSlotIds = (ceSlots + deSlots + extSlots).distinct().sorted().toMutableList()
        if (!appDirExists && allSlotIds.isEmpty()) return null

        val now = System.currentTimeMillis()
        val liveExists = fs.lstat(paths.liveCe(safePkg)).isDir
        val activeId = when {
            "main" !in allSlotIds -> {
                allSlotIds.add(0, "main")
                "main"
            }
            liveExists -> {
                // Keep a synthetic active slot id that does not collide with any parked folder.
                var candidate = "recovered_active"
                var idx = 1
                while (candidate in allSlotIds) {
                    candidate = "recovered_active_$idx"
                    idx++
                }
                allSlotIds.add(0, candidate)
                candidate
            }
            else -> allSlotIds.first()
        }

        val slots = allSlotIds.mapIndexed { idx, slotId ->
            val label = when (slotId) {
                "main" -> "Main"
                else -> "Recovered ${idx + 1}"
            }
            val color = AccountColor.entries[idx % AccountColor.entries.size].key
            AccountSlot(
                id = slotId,
                name = label,
                colorKey = color,
                isActive = slotId == activeId,
                includeExternal = slotId in extSlots,
                ceInode = if (slotId == activeId) fs.lstat(paths.liveCe(safePkg)).toInode()
                else fs.lstat(paths.slotCe(safePkg, slotId)).toInode(),
                deInode = if (slotId == activeId) fs.lstat(paths.liveDe(safePkg)).toInode()
                else fs.lstat(paths.slotDe(safePkg, slotId)).toInode(),
                createdAtMs = now,
                lastUsedAtMs = now
            )
        }

        return AppMetadata(
            packageName = safePkg,
            activeSlotId = activeId,
            includeExternalByDefault = extSlots.isNotEmpty(),
            slots = slots
        )
    }

    private fun parseAppMetadata(pkg: String, obj: Map<String, Any?>): AppMetadata? = runCatching {
        val active = obj.optString("activeSlotId")
        Validators.validateSlotId(active)
        val extDefault = obj.optBoolean("includeExternalByDefault", false)
        val slots = obj.optObjectList("slots").map { s ->
            val id = Validators.validateSlotId(s.optString("id"))
            AccountSlot(
                id = id,
                name = Validators.sanitizeDisplayName(s.optString("name"), "Account"),
                colorKey = s.optString("colorKey", AccountColor.BLUE.key),
                isActive = id == active,
                includeExternal = s.optBoolean("includeExternal", false),
                lastKnownUid = s.optInt("lastKnownUid", -1),
                lastCeContext = s.optString("lastCeContext"),
                lastDeContext = s.optString("lastDeContext"),
                lastExtContext = s.optString("lastExtContext"),
                ceInode = s.optObject("ceInode")?.let { FileInode(it.optLong("dev"), it.optLong("ino")) },
                deInode = s.optObject("deInode")?.let { FileInode(it.optLong("dev"), it.optLong("ino")) },
                extInode = s.optObject("extInode")?.let { FileInode(it.optLong("dev"), it.optLong("ino")) },
                cachedSizeBytes = s.optLong("cachedSizeBytes", -1L),
                createdAtMs = s.optLong("createdAtMs", 0L),
                lastUsedAtMs = s.optLong("lastUsedAtMs", 0L)
            )
        }
        require(slots.isNotEmpty()) { "Metadata has no slots" }
        AppMetadata(
            version = obj.optInt("version", 2),
            packageName = pkg,
            activeSlotId = if (slots.any { it.id == active }) active else slots.first().id,
            includeExternalByDefault = extDefault,
            slots = slots
        )
    }.getOrNull()
}
