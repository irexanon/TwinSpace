package com.example.domain

import java.util.UUID

/**
 * 7-day Trash manager backed by atomic `RENAME_NOREPLACE` moves.
 * Nothing is permanently deleted except explicit user Trash actions or expired items
 * strictly validated inside `<vault>/trash/`.
 */
class TrashManager(
    private val fs: FileSystem,
    private val paths: VaultPaths
) {
    companion object {
        const val RETENTION_MS: Long = 7L * 24L * 60L * 60L * 1000L
    }

    fun newTrashId(nowMs: Long = System.currentTimeMillis()): String {
        val suffix = UUID.randomUUID().toString().replace("-", "").lowercase().take(8)
        return "trash_${nowMs}_$suffix"
    }

    /**
     * Derives a deterministic valid trash ID from [baseTrashId] + [discriminator]
     * so crash recovery can locate and verify partial multi-slot trash moves.
     */
    fun deterministicTrashId(baseTrashId: String, discriminator: String): String {
        val parts = baseTrashId.split('_')
        val ts = parts.getOrNull(1)?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: "0"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$baseTrashId:$discriminator".toByteArray(Charsets.UTF_8))
            .take(4)
            .joinToString("") { "%02x".format(it) }
        return "trash_${ts}_$digest"
    }

    fun moveDirToTrash(
        srcPath: String,
        trashScope: String, // "ce", "de", "ext", "bind_slot", "bind_app"
        trashId: String,
        subName: String
    ): Int {
        val srcSt = fs.lstat(srcPath)
        if (!srcSt.exists) return FileSystem.ERR_OK
        if (srcSt.isSymlink) return FileSystem.ERR_ELOOP
        val root = when (trashScope) {
            "ce" -> paths.trashDirCe(trashId)
            "de" -> paths.trashDirDe(trashId)
            "ext" -> paths.trashDirExt(trashId)
            "bind_slot", "bind_app" -> paths.bindTrashDir(trashId)
            else -> return FileSystem.ERR_EINVAL
        }
        val mkRc = fs.mkdirsNoFollow(root, 0b111_000_000)
        if (mkRc != FileSystem.ERR_OK) return mkRc
        val dst = "$root/$subName"
        if (fs.lstat(dst).exists) return FileSystem.ERR_EEXIST
        val rc = fs.renameAt2(srcPath, dst, FileSystem.RENAME_NOREPLACE)
        if (rc == FileSystem.ERR_OK) {
            fs.fsyncDir(root)
            return FileSystem.ERR_OK
        }
        if (rc == FileSystem.ERR_ENOSYS || rc == FileSystem.ERR_EINVAL) {
            // Preflight already checked destination does not exist.
            val prc = fs.renamePlain(srcPath, dst)
            if (prc == FileSystem.ERR_OK) fs.fsyncDir(root)
            return prc
        }
        return rc
    }

    fun writeTrashManifest(item: TrashItem): Int {
        val dir = if (item.isBindVault) paths.bindTrashDir(item.trashId) else paths.trashDirCe(item.trashId)
        val manifestPath = if (item.isBindVault) paths.bindTrashManifest(item.trashId) else paths.trashManifest(item.trashId)
        val mkRc = fs.mkdirsNoFollow(dir, 0b111_000_000)
        if (mkRc != FileSystem.ERR_OK) return mkRc
        val map = linkedMapOf<String, Any?>(
            "trashId" to item.trashId,
            "origin" to item.origin.name,
            "packageName" to item.packageName,
            "slotId" to item.slotId,
            "displayName" to item.displayName,
            "hasCe" to item.hasCe,
            "hasDe" to item.hasDe,
            "hasExt" to item.hasExt,
            "sizeBytes" to item.sizeBytes,
            "createdAtMs" to item.createdAtMs,
            "expiresAtMs" to item.expiresAtMs,
            "isBindVault" to item.isBindVault
        )
        return fs.writeFileAtomic(
            manifestPath,
            SimpleJson.stringify(map).toByteArray(Charsets.UTF_8),
            0b110_000_000
        )
    }

    fun listItems(): List<TrashItem> {
        val ceIds = fs.listDir(paths.trashRootCe())
            ?.filter { it.kind == FileSystem.EntryKind.DIR && runCatching { Validators.validateTrashId(it.name) }.isSuccess }
            ?.map { it.name } ?: emptyList()
        val bindIds = fs.listDir(paths.bindTrashRoot())
            ?.filter { it.kind == FileSystem.EntryKind.DIR && runCatching { Validators.validateTrashId(it.name) }.isSuccess }
            ?.map { it.name } ?: emptyList()
        return (ceIds + bindIds).distinct()
            .mapNotNull { readManifest(it) }
            .sortedByDescending { it.createdAtMs }
    }

    fun readManifest(trashId: String): TrashItem? {
        val safeId = runCatching { Validators.validateTrashId(trashId) }.getOrNull() ?: return null
        val raw = fs.readFileNoFollow(paths.bindTrashManifest(safeId), maxBytes = 64 * 1024)
            ?: fs.readFileNoFollow(paths.trashManifest(safeId), maxBytes = 64 * 1024)
            ?: return null
        val obj = SimpleJson.parseObject(raw.decodeToString()) ?: return null
        return runCatching {
            val ceDir = paths.trashDirCe(safeId)
            val deDir = paths.trashDirDe(safeId)
            val extDir = paths.trashDirExt(safeId)
            val bindDir = paths.bindTrashDir(safeId)
            val savedSize = obj.optLong("sizeBytes", -1L)
            val actualSize = if (savedSize >= 0L) savedSize else {
                TreeOps.computeDirSize(fs, ceDir) +
                    TreeOps.computeDirSize(fs, deDir) +
                    TreeOps.computeDirSize(fs, extDir) +
                    TreeOps.computeDirSize(fs, bindDir)
            }
            val inferredBind = fs.lstat(paths.bindTrashManifest(safeId)).exists
            TrashItem(
                trashId = safeId,
                origin = TrashOrigin.valueOf(obj.optString("origin", TrashOrigin.DELETED_ACCOUNT.name)),
                packageName = obj.optString("packageName"),
                slotId = obj.optString("slotId"),
                displayName = obj.optString("displayName", "Account"),
                hasCe = obj.optBoolean("hasCe", false),
                hasDe = obj.optBoolean("hasDe", false),
                hasExt = obj.optBoolean("hasExt", false),
                sizeBytes = actualSize,
                createdAtMs = obj.optLong("createdAtMs", 0L),
                expiresAtMs = obj.optLong("expiresAtMs", 0L),
                isBindVault = obj.optBoolean("isBindVault", inferredBind)
            )
        }.getOrNull()
    }

    fun totalTrashSizeBytes(): Long = listItems().sumOf { it.sizeBytes.coerceAtLeast(0L) }

    /**
     * Permanently removes a single trashed item after strict path validation.
     */
    fun deleteForever(trashId: String): Int {
        val safeId = Validators.validateTrashId(trashId)
        val ce = paths.trashDirCe(safeId)
        val de = paths.trashDirDe(safeId)
        val ext = paths.trashDirExt(safeId)
        val bind = paths.bindTrashDir(safeId)
        var err = FileSystem.ERR_OK
        if (fs.lstat(ce).exists) {
            val rc = TreeOps.purgeTrashOrPart(fs, ce, paths)
            if (rc != FileSystem.ERR_OK) err = rc
        }
        if (fs.lstat(de).exists) {
            val rc = TreeOps.purgeTrashOrPart(fs, de, paths)
            if (rc != FileSystem.ERR_OK) err = rc
        }
        if (fs.lstat(ext).exists) {
            val rc = TreeOps.purgeTrashOrPart(fs, ext, paths)
            if (rc != FileSystem.ERR_OK) err = rc
        }
        if (fs.lstat(bind).exists) {
            val rc = TreeOps.purgeTrashOrPart(fs, bind, paths)
            if (rc != FileSystem.ERR_OK) err = rc
        }
        return err
    }

    fun purgeExpired(nowMs: Long = System.currentTimeMillis()): Int {
        var purged = 0
        for (item in listItems()) {
            if (nowMs >= item.expiresAtMs) {
                if (deleteForever(item.trashId) == FileSystem.ERR_OK) purged++
            }
        }
        return purged
    }

    fun emptyAll(): Int {
        var purged = 0
        for (item in listItems()) {
            if (deleteForever(item.trashId) == FileSystem.ERR_OK) purged++
        }
        return purged
    }

    /**
     * Restores a deleted parked account (or reset data) from trash back to its original slot
     * via `RENAME_NOREPLACE`. Refuses to overwrite any existing destination.
     */
    fun restoreDeletedSlot(
        item: TrashItem,
        metadataStore: MetadataStore
    ): EngineResult<AccountSlot> {
        val safePkg = Validators.validatePackageName(item.packageName)
        val safeSlot = Validators.validateSlotId(item.slotId)
        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return EngineResult.Err(
                title = "App is no longer managed",
                detail = "Cannot undo because $safePkg was removed from TwinSpace.",
                nextStep = "Add the app back first if you want to keep using it."
            )

        if (item.isBindVault && meta.switchMode == SwitchEngineMode.BIND_MOUNT && safeSlot != "main") {
            val trashSlotRoot = "${paths.bindTrashDir(item.trashId)}/slot"
            val dstSlotRoot = paths.bindSlotRoot(safePkg, safeSlot)
            val dstCe = paths.bindSlotCe(safePkg, safeSlot)
            val dstDe = paths.bindSlotDe(safePkg, safeSlot)
            val dstExt = paths.bindSlotExt(safePkg, safeSlot)
            if (fs.lstat(trashSlotRoot).exists && fs.lstat(dstSlotRoot).exists) {
                return EngineResult.Err(
                    title = "Destination already exists",
                    detail = "A folder already exists for ${item.displayName}.",
                    nextStep = "TwinSpace never overwrites existing account data."
                )
            }
            if (fs.lstat(trashSlotRoot).exists) {
                metadataStore.ensureBindTraversalDirs(safePkg)
                val rc = moveNoReplace(trashSlotRoot, dstSlotRoot)
                if (rc != FileSystem.ERR_OK) {
                    return EngineResult.Err("Restore failed", fs.errnoName(rc), "Data remains safely in Trash.", rc)
                }
                fs.chmodNoFollow(dstSlotRoot, 0b111_001_001)
                fs.fsyncDir(paths.bindSlotsDir(safePkg))
            }
            val now = System.currentTimeMillis()
            val restoredSlot = meta.slots.firstOrNull { it.id == safeSlot }?.copy(
                ceInode = fs.lstat(dstCe).toInode(),
                deInode = fs.lstat(dstDe).toInode(),
                extInode = fs.lstat(dstExt).toInode(),
                lastUsedAtMs = now
            ) ?: AccountSlot(
                id = safeSlot,
                name = item.displayName,
                colorKey = AccountColor.BLUE.key,
                isActive = false,
                includeExternal = item.hasExt,
                ceInode = fs.lstat(dstCe).toInode(),
                deInode = fs.lstat(dstDe).toInode(),
                extInode = fs.lstat(dstExt).toInode(),
                createdAtMs = item.createdAtMs,
                lastUsedAtMs = now
            )
            val updatedSlots = if (meta.slots.any { it.id == safeSlot }) {
                meta.slots.map { if (it.id == safeSlot) restoredSlot else it }
            } else {
                meta.slots + restoredSlot
            }
            metadataStore.write(meta.copy(slots = updatedSlots))
            deleteForever(item.trashId)
            return EngineResult.Ok(restoredSlot)
        }

        val trashCeData = "${paths.trashDirCe(item.trashId)}/data"
        val trashDeData = "${paths.trashDirDe(item.trashId)}/data"
        val trashExtData = "${paths.trashDirExt(item.trashId)}/data"

        val dstCe = paths.slotCe(safePkg, safeSlot)
        val dstDe = paths.slotDe(safePkg, safeSlot)
        val dstExt = paths.slotExt(safePkg, safeSlot)

        // Preflight: refuse to overwrite existing slot data!
        if (fs.lstat(trashCeData).exists && fs.lstat(dstCe).exists) {
            return EngineResult.Err(
                title = "Destination already exists",
                detail = "A folder already exists for ${item.displayName}.",
                nextStep = "TwinSpace never overwrites existing account data."
            )
        }
        if (fs.lstat(trashDeData).exists && fs.lstat(dstDe).exists) {
            return EngineResult.Err(
                title = "Destination already exists",
                detail = "Protected data already exists for ${item.displayName}.",
                nextStep = "TwinSpace never overwrites existing account data."
            )
        }

        if (fs.lstat(trashCeData).exists) {
            fs.mkdirsNoFollow(paths.slotsDirCe(safePkg))
            val rc = moveNoReplace(trashCeData, dstCe)
            if (rc != FileSystem.ERR_OK) {
                return EngineResult.Err("Restore failed", fs.errnoName(rc), "Data remains safely in Trash.", rc)
            }
            fs.fsyncDir(paths.slotsDirCe(safePkg))
        }
        if (fs.lstat(trashDeData).exists) {
            fs.mkdirsNoFollow(paths.slotsDirDe(safePkg))
            val rc = moveNoReplace(trashDeData, dstDe)
            if (rc != FileSystem.ERR_OK) {
                return EngineResult.Err("Restore failed", fs.errnoName(rc), "Data remains safely in Trash.", rc)
            }
            fs.fsyncDir(paths.slotsDirDe(safePkg))
        }
        if (fs.lstat(trashExtData).exists) {
            fs.mkdirsNoFollow(paths.slotsDirExt(safePkg))
            val rc = moveNoReplace(trashExtData, dstExt)
            if (rc != FileSystem.ERR_OK) {
                return EngineResult.Err("Restore failed", fs.errnoName(rc), "External data remains safely in Trash.", rc)
            }
            fs.fsyncDir(paths.slotsDirExt(safePkg))
        }

        val now = System.currentTimeMillis()
        val restoredSlot = meta.slots.firstOrNull { it.id == safeSlot }?.copy(
            ceInode = fs.lstat(dstCe).toInode(),
            deInode = fs.lstat(dstDe).toInode(),
            extInode = fs.lstat(dstExt).toInode(),
            lastUsedAtMs = now
        ) ?: AccountSlot(
            id = safeSlot,
            name = item.displayName,
            colorKey = AccountColor.BLUE.key,
            isActive = false,
            includeExternal = item.hasExt,
            ceInode = fs.lstat(dstCe).toInode(),
            deInode = fs.lstat(dstDe).toInode(),
            extInode = fs.lstat(dstExt).toInode(),
            createdAtMs = item.createdAtMs,
            lastUsedAtMs = now
        )

        val updatedSlots = if (meta.slots.any { it.id == safeSlot }) {
            meta.slots.map { if (it.id == safeSlot) restoredSlot else it }
        } else {
            meta.slots + restoredSlot
        }
        metadataStore.write(meta.copy(slots = updatedSlots))
        deleteForever(item.trashId)
        return EngineResult.Ok(restoredSlot)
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
