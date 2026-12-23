package com.example.domain

/**
 * Fsync-backed write-ahead journal for TwinSpace vault operations.
 * Written before the first filesystem mutation; cleared only after verification & commit.
 */
class JournalStore(
    private val fs: FileSystem,
    private val paths: VaultPaths
) {

    sealed class JournalReadResult {
        data object Absent : JournalReadResult()
        data class Valid(val entry: JournalEntry, val rawJson: String) : JournalReadResult()
        data class UnreadableOrCorrupt(
            val reason: String,
            val stat: FileSystem.Stat,
            val rawSnippet: String = ""
        ) : JournalReadResult()
    }

    fun inspect(): JournalReadResult {
        val path = paths.journalFile()
        val st = fs.lstat(path)
        if (st.errno == FileSystem.ERR_ENOENT) {
            return JournalReadResult.Absent
        }
        if (st.errno != FileSystem.ERR_OK) {
            return JournalReadResult.UnreadableOrCorrupt(
                reason = "Cannot inspect journal (${fs.errnoName(st.errno)})",
                stat = st
            )
        }
        if (st.isSymlink || !st.isFile) {
            return JournalReadResult.UnreadableOrCorrupt(
                reason = if (st.isSymlink) "Journal path is a symlink" else "Journal path is not a regular file",
                stat = st
            )
        }
        val raw = fs.readFileNoFollow(path, maxBytes = 128 * 1024)
            ?: return JournalReadResult.UnreadableOrCorrupt(
                reason = "Journal file could not be read (${st.size} bytes)",
                stat = st
            )
        val text = runCatching { raw.decodeToString() }.getOrNull()
            ?: return JournalReadResult.UnreadableOrCorrupt(
                reason = "Journal file contains invalid UTF-8 bytes",
                stat = st
            )
        val obj = SimpleJson.parseObject(text)
            ?: return JournalReadResult.UnreadableOrCorrupt(
                reason = "Journal JSON is corrupt or truncated",
                stat = st,
                rawSnippet = text.take(512)
            )
        val opId = obj.optString("opId")
        val opRaw = obj.optString("operation")
        val op = runCatching { JournalOperation.valueOf(opRaw) }.getOrNull()
        val pkg = obj.optString("packageName")
        val fromSlotId = obj.optString("fromSlotId")
        val toSlotId = obj.optString("toSlotId")
        val phase = obj.optString("phase")

        if (opId.isBlank() || op == null || !Validators.isValidPackageName(pkg) || phase.isBlank()) {
            return JournalReadResult.UnreadableOrCorrupt(
                reason = "Journal JSON is missing required fields",
                stat = st,
                rawSnippet = text.take(512)
            )
        }
        val slotsValid = when (op) {
            JournalOperation.SWITCH ->
                Validators.isValidSlotId(fromSlotId) && Validators.isValidSlotId(toSlotId)
            JournalOperation.RESET,
            JournalOperation.DELETE_SLOT,
            JournalOperation.REMOVE_APP ->
                Validators.isValidSlotId(fromSlotId) &&
                    (toSlotId.isBlank() || Validators.isValidSlotId(toSlotId))
            JournalOperation.DUPLICATE ->
                Validators.isValidSlotId(fromSlotId) && Validators.isValidSlotId(toSlotId)
            JournalOperation.RESTORE,
            JournalOperation.MIGRATE ->
                (fromSlotId.isBlank() || Validators.isValidSlotId(fromSlotId)) &&
                    Validators.isValidSlotId(toSlotId)
        }
        if (!slotsValid) {
            return JournalReadResult.UnreadableOrCorrupt(
                reason = "Journal JSON contains invalid slot identifier(s)",
                stat = st,
                rawSnippet = text.take(512)
            )
        }

        val entry = runCatching {
            JournalEntry(
                opId = opId,
                operation = op,
                packageName = pkg,
                fromSlotId = fromSlotId,
                toSlotId = toSlotId,
                phase = phase,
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
                switchMode = runCatching {
                    SwitchEngineMode.valueOf(obj.optString("switchMode", SwitchEngineMode.RENAME.name))
                }.getOrDefault(SwitchEngineMode.RENAME),
                startedAtMs = obj.optLong("startedAtMs", 0L),
                lastError = obj.optString("lastError")
            )
        }.getOrNull() ?: return JournalReadResult.UnreadableOrCorrupt(
            reason = "Journal entry fields could not be decoded",
            stat = st,
            rawSnippet = text.take(512)
        )
        return JournalReadResult.Valid(entry, text)
    }

    fun existsOrUnreadable(): Boolean = inspect() !is JournalReadResult.Absent

    fun read(): JournalEntry? = (inspect() as? JournalReadResult.Valid)?.entry

    fun write(entry: JournalEntry): Int {
        when (val current = inspect()) {
            JournalReadResult.Absent -> Unit
            is JournalReadResult.UnreadableOrCorrupt -> return FileSystem.ERR_EEXIST
            is JournalReadResult.Valid -> {
                val sameOperation = current.entry.opId.isNotBlank() &&
                    current.entry.opId == entry.opId &&
                    current.entry.operation == entry.operation &&
                    current.entry.packageName == entry.packageName
                if (!sameOperation) {
                    return FileSystem.ERR_EEXIST
                }
            }
        }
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
            "switchMode" to entry.switchMode.name,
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
