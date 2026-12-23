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
        val renameEntries = fs.listDir("${paths.ceVault}/apps")
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidPackageName(it.name) }
            ?.map { it.name } ?: emptyList()
        val bindEntries = fs.listDir(paths.bindAppsRoot())
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidPackageName(it.name) }
            ?.map { it.name } ?: emptyList()
        return (renameEntries + bindEntries).distinct().sorted()
    }

    fun read(pkg: String): AppMetadata? {
        val safePkg = Validators.validatePackageName(pkg)
        val bindRaw = fs.readFileNoFollow(paths.bindMetaFile(safePkg), maxBytes = 256 * 1024)
        if (bindRaw != null) {
            val obj = SimpleJson.parseObject(bindRaw.decodeToString())
            if (obj != null) {
                parseAppMetadata(safePkg, obj, defaultMode = SwitchEngineMode.BIND_MOUNT)?.let { return it }
            }
        }
        val raw = fs.readFileNoFollow(paths.metaFile(safePkg), maxBytes = 256 * 1024) ?: return null
        val obj = SimpleJson.parseObject(raw.decodeToString()) ?: return null
        return parseAppMetadata(safePkg, obj, defaultMode = SwitchEngineMode.RENAME)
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
        val targetMetaPath: String
        val parentDirToSync: String

        if (meta.switchMode == SwitchEngineMode.BIND_MOUNT) {
            val mkRc = ensureBindTraversalDirs(safePkg)
            if (mkRc != FileSystem.ERR_OK) return mkRc
            targetMetaPath = paths.bindMetaFile(safePkg)
            parentDirToSync = paths.bindAppDir(safePkg)
        } else {
            val mkRc = fs.mkdirsNoFollow(paths.slotsDirCe(safePkg), 0b111_000_000)
            if (mkRc != FileSystem.ERR_OK) return mkRc
            targetMetaPath = paths.metaFile(safePkg)
            parentDirToSync = paths.appDirCe(safePkg)
        }

        val json = linkedMapOf<String, Any?>(
            "version" to meta.version,
            "packageName" to safePkg,
            "switchMode" to meta.switchMode.name,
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
        val rc = fs.writeFileAtomic(targetMetaPath, bytes, 0b110_000_000)
        if (rc == FileSystem.ERR_OK) {
            fs.fsyncDir(parentDirToSync)
        }
        return rc
    }

    fun ensureBindTraversalDirs(pkg: String): Int {
        val safePkg = Validators.validatePackageName(pkg)
        val dirs = listOf(
            paths.bindVault,
            paths.bindAppsRoot(),
            paths.bindAppDir(safePkg),
            paths.bindSlotsDir(safePkg)
        )
        for (d in dirs) {
            val st = fs.lstat(d)
            if (st.isSymlink) return FileSystem.ERR_ELOOP
            if (!st.exists) {
                val rc = fs.mkdirsNoFollow(d, 0b111_001_001)
                if (rc != FileSystem.ERR_OK && rc != FileSystem.ERR_EEXIST) return rc
            }
            fs.lchownNoFollow(d, 0, 0)
            fs.chmodNoFollow(d, 0b111_001_001)
        }
        return FileSystem.ERR_OK
    }

    /**
     * Reconstructs [AppMetadata] from the folders on disk when `meta.json` is missing/corrupt.
     * Supports both Safe Bind-Mount storage (`/data/local/.twinspace_vault`) and Stealth Rename storage.
     */
    fun rebuildFromFolders(pkg: String): AppMetadata? {
        val safePkg = Validators.validatePackageName(pkg)
        val bindAppExists = fs.lstat(paths.bindAppDir(safePkg)).isDir
        val bindSlotIds = fs.listDir(paths.bindSlotsDir(safePkg))
            ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidSlotId(it.name) }
            ?.map { it.name }
            ?.distinct()
            ?.sorted() ?: emptyList()

        if (bindAppExists || bindSlotIds.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val allIds = bindSlotIds.toMutableList()
            if ("main" !in allIds) allIds.add(0, "main")

            val zygoteCeInode = fs.statInZygote(paths.liveCe(safePkg)).toInode()
            val liveCeInode = fs.lstat(paths.liveCe(safePkg)).toInode()
            val mountedSlot = allIds.firstOrNull { slotId ->
                slotId != "main" &&
                    zygoteCeInode != null &&
                    zygoteCeInode == fs.lstat(paths.bindSlotCe(safePkg, slotId)).toInode()
            }
            val activeId = mountedSlot ?: "main"

            val slots = allIds.mapIndexed { idx, slotId ->
                val label = when (slotId) {
                    "main" -> "Main"
                    else -> "Account ${idx + 1}"
                }
                val color = AccountColor.entries[idx % AccountColor.entries.size].key
                val cePath = if (slotId == "main") paths.liveCe(safePkg) else paths.bindSlotCe(safePkg, slotId)
                val dePath = if (slotId == "main") paths.liveDe(safePkg) else paths.bindSlotDe(safePkg, slotId)
                val extPath = if (slotId == "main") paths.liveExt(safePkg) else paths.bindSlotExt(safePkg, slotId)
                AccountSlot(
                    id = slotId,
                    name = label,
                    colorKey = color,
                    isActive = slotId == activeId,
                    includeExternal = fs.lstat(extPath).isDir,
                    ceInode = if (slotId == "main") liveCeInode else fs.lstat(cePath).toInode(),
                    deInode = fs.lstat(dePath).toInode(),
                    extInode = fs.lstat(extPath).toInode(),
                    createdAtMs = now,
                    lastUsedAtMs = now
                )
            }
            return AppMetadata(
                packageName = safePkg,
                activeSlotId = activeId,
                includeExternalByDefault = slots.any { it.id != "main" && it.includeExternal },
                slots = slots,
                switchMode = SwitchEngineMode.BIND_MOUNT
            )
        }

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
            slots = slots,
            switchMode = SwitchEngineMode.RENAME
        )
    }

    private fun parseAppMetadata(
        pkg: String,
        obj: Map<String, Any?>,
        defaultMode: SwitchEngineMode
    ): AppMetadata? = runCatching {
        val active = obj.optString("activeSlotId")
        Validators.validateSlotId(active)
        val extDefault = obj.optBoolean("includeExternalByDefault", false)
        val modeName = obj.optString("switchMode", defaultMode.name)
        val switchMode = runCatching { SwitchEngineMode.valueOf(modeName) }.getOrDefault(defaultMode)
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
            slots = slots,
            switchMode = switchMode
        )
    }.getOrNull()
}
