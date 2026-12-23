package com.example.domain

/**
 * Fsync-backed write-ahead journal for TwinSpace vault operations.
 * Written before the first filesystem mutation; cleared only after verification & commit.
 */
class JournalStore(
    private val fs: FileSystem,
    private val paths: VaultPaths
) {

    fun read(): JournalEntry? {
        val raw = fs.readFileNoFollow(paths.journalFile(), maxBytes = 128 * 1024) ?: return null
        val obj = SimpleJson.parseObject(raw.decodeToString()) ?: return null
        return runCatching {
            JournalEntry(
                opId = obj.optString("opId"),
                operation = JournalOperation.valueOf(obj.optString("operation", "SWITCH")),
                packageName = obj.optString("packageName"),
                fromSlotId = obj.optString("fromSlotId"),
                toSlotId = obj.optString("toSlotId"),
                phase = obj.optString("phase"),
                wasEnabledBefore = obj.optBoolean("wasEnabledBefore", true),
                swapExt = obj.optBoolean("swapExt", false),
                exchangeSupported = obj.optBoolean("exchangeSupported", false),
                capturedUid = obj.optInt("capturedUid", -1),
                capturedCeCtx = obj.optString("capturedCeCtx"),
                capturedDeCtx = obj.optString("capturedDeCtx"),
                capturedExtCtx = obj.optString("capturedExtCtx"),
                trashId = obj.optString("trashId"),
                liveCeInodeBefore = readInode(obj.optObject("liveCeInodeBefore")),
                liveDeInodeBefore = readInode(obj.optObject("liveDeInodeBefore")),
                liveExtInodeBefore = readInode(obj.optObject("liveExtInodeBefore")),
                targetCeInodeBefore = readInode(obj.optObject("targetCeInodeBefore")),
                targetDeInodeBefore = readInode(obj.optObject("targetDeInodeBefore")),
                targetExtInodeBefore = readInode(obj.optObject("targetExtInodeBefore")),
                ceParked = obj.optBoolean("ceParked", false),
                deParked = obj.optBoolean("deParked", false),
                extParked = obj.optBoolean("extParked", false),
                ceActivated = obj.optBoolean("ceActivated", false),
                deActivated = obj.optBoolean("deActivated", false),
                extActivated = obj.optBoolean("extActivated", false),
                quarantinedCeTrashId = obj.optString("quarantinedCeTrashId"),
                quarantinedDeTrashId = obj.optString("quarantinedDeTrashId"),
                quarantinedExtTrashId = obj.optString("quarantinedExtTrashId"),
                startedAtMs = obj.optLong("startedAtMs", 0L),
                lastError = obj.optString("lastError")
            )
        }.getOrNull()
    }

    fun write(entry: JournalEntry): Int {
        val mkRc = fs.mkdirsNoFollow(paths.ceVault, 0b111_000_000)
        if (mkRc != FileSystem.ERR_OK) return mkRc
        val map = linkedMapOf<String, Any?>(
            "opId" to entry.opId,
            "operation" to entry.operation.name,
            "packageName" to entry.packageName,
            "fromSlotId" to entry.fromSlotId,
            "toSlotId" to entry.toSlotId,
            "phase" to entry.phase,
            "wasEnabledBefore" to entry.wasEnabledBefore,
            "swapExt" to entry.swapExt,
            "exchangeSupported" to entry.exchangeSupported,
            "capturedUid" to entry.capturedUid,
            "capturedCeCtx" to entry.capturedCeCtx,
            "capturedDeCtx" to entry.capturedDeCtx,
            "capturedExtCtx" to entry.capturedExtCtx,
            "trashId" to entry.trashId,
            "liveCeInodeBefore" to writeInode(entry.liveCeInodeBefore),
            "liveDeInodeBefore" to writeInode(entry.liveDeInodeBefore),
            "liveExtInodeBefore" to writeInode(entry.liveExtInodeBefore),
            "targetCeInodeBefore" to writeInode(entry.targetCeInodeBefore),
            "targetDeInodeBefore" to writeInode(entry.targetDeInodeBefore),
            "targetExtInodeBefore" to writeInode(entry.targetExtInodeBefore),
            "ceParked" to entry.ceParked,
            "deParked" to entry.deParked,
            "extParked" to entry.extParked,
            "ceActivated" to entry.ceActivated,
            "deActivated" to entry.deActivated,
            "extActivated" to entry.extActivated,
            "quarantinedCeTrashId" to entry.quarantinedCeTrashId,
            "quarantinedDeTrashId" to entry.quarantinedDeTrashId,
            "quarantinedExtTrashId" to entry.quarantinedExtTrashId,
            "startedAtMs" to entry.startedAtMs,
            "lastError" to entry.lastError
        )
        val bytes = SimpleJson.stringify(map).toByteArray(Charsets.UTF_8)
        return fs.writeFileAtomic(paths.journalFile(), bytes, 0b110_000_000)
    }

    fun clear(): Int {
        val rc = fs.unlinkFile(paths.journalFile())
        if (rc == FileSystem.ERR_OK || rc == FileSystem.ERR_ENOENT) {
            fs.fsyncDir(paths.ceVault)
            return FileSystem.ERR_OK
        }
        return rc
    }

    private fun writeInode(inode: FileInode?): Map<String, Any?>? =
        inode?.let { mapOf("dev" to it.dev, "ino" to it.ino) }

    private fun readInode(obj: Map<String, Any?>?): FileInode? {
        obj ?: return null
        val dev = obj.optLongOrNull("dev") ?: return null
        val ino = obj.optLongOrNull("ino") ?: return null
        return FileInode(dev, ino)
    }
}
