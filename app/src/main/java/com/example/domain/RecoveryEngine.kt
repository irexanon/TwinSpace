package com.example.domain

/**
 * Recovers interrupted vault operations from the fsynced write-ahead journal.
 *
 * Called on app start, after first user unlock (`ACTION_USER_UNLOCKED`), and at the start
 * of every locked vault operation. Guarantees:
 * - Never loses or mixes account data.
 * - Re-enables the target app if it was enabled before the interrupted operation.
 * - Cleans up partial `.part` staging dirs left by interrupted duplicate/restore/migration.
 * - Rebuilds missing/corrupted metadata from folders on disk.
 */
class RecoveryEngine(
    private val fs: FileSystem,
    private val paths: VaultPaths,
    private val journalStore: JournalStore,
    private val metadataStore: MetadataStore,
    private val trashManager: TrashManager
) {
    data class RecoveryReport(
        val didRecover: Boolean,
        val summary: String,
        val warning: String? = null
    )

    /**
     * MUST be called while the caller holds the global vault lock.
     */
    fun recoverIfNeeded(): RecoveryReport {
        val entry = journalStore.read() ?: return RecoveryReport(false, "No recovery needed")
        val report = when (entry.operation) {
            JournalOperation.SWITCH -> recoverSwitch(entry)
            JournalOperation.RESET -> recoverReset(entry)
            JournalOperation.DELETE_SLOT -> recoverDeleteSlot(entry)
            JournalOperation.REMOVE_APP -> recoverRemoveApp(entry)
            JournalOperation.DUPLICATE,
            JournalOperation.RESTORE -> recoverStagedCopy(entry)
            JournalOperation.MIGRATE -> recoverMigration(entry)
        }
        // Always ensure target app isn't stranded disabled if it was enabled beforehand.
        if (entry.packageName.isNotBlank() && Validators.isValidPackageName(entry.packageName)) {
            if (entry.wasEnabledBefore && !fs.isPackageEnabled(entry.packageName)) {
                fs.enablePackage(entry.packageName)
            }
        }
        return report
    }

    private fun recoverSwitch(entry: JournalEntry): RecoveryReport {
        val pkg = Validators.validatePackageName(entry.packageName)
        val fromId = Validators.validateSlotId(entry.fromSlotId)
        val toId = Validators.validateSlotId(entry.toSlotId)
        val meta = metadataStore.readOrRebuild(pkg)
            ?: return clearAndReport(entry, "Cleared orphan switch journal for $pkg")

        if (entry.phase == "LOCKING") {
            return clearAndReport(entry, "Recovered interrupted app lock for $pkg")
        }

        // Ensure target is stopped while rearranging directories.
        fs.forceStopPackage(pkg)

        val liveCe = paths.liveCe(pkg)
        val liveDe = paths.liveDe(pkg)
        val liveExt = paths.liveExt(pkg)

        val fromCe = paths.slotCe(pkg, fromId)
        val fromDe = paths.slotDe(pkg, fromId)
        val fromExt = paths.slotExt(pkg, fromId)
        val fromCeTmp = paths.slotCeTmp(pkg, fromId)
        val fromDeTmp = paths.slotDeTmp(pkg, fromId)
        val fromExtTmp = paths.slotExtTmp(pkg, fromId)

        val toCe = paths.slotCe(pkg, toId)
        val toDe = paths.slotDe(pkg, toId)
        val toExt = paths.slotExt(pkg, toId)

        val allActivated = (entry.ceActivated || (!fs.lstat(toCe).exists && fs.lstat(liveCe).exists && fs.lstat(fromCe).exists)) &&
            (entry.deActivated || (!fs.lstat(toDe).exists && fs.lstat(liveDe).exists && fs.lstat(fromDe).exists)) &&
            (!entry.swapExt || entry.extActivated || (!fs.lstat(toExt).exists && fs.lstat(liveExt).exists && fs.lstat(fromExt).exists))

        // If we already crossed activation (all intended target dirs are live or parked), ROLL FORWARD!
        if (entry.phase in setOf("ACTIVATED", "LABELED", "VERIFIED", "COMMITTED") || allActivated) {
            finalizeTmpRename(fromCeTmp, fromCe, paths.slotsDirCe(pkg))
            finalizeTmpRename(fromDeTmp, fromDe, paths.slotsDirDe(pkg))
            if (entry.swapExt) finalizeTmpRename(fromExtTmp, fromExt, paths.slotsDirExt(pkg))

            // Ensure live dirs exist and are labeled correctly for the current UID.
            val uid = resolveUid(pkg, entry.capturedUid)
            if (uid > 10000) {
                ensureEmptyDirIfMissing(liveCe, uid, entry.capturedCeCtx)
                ensureEmptyDirIfMissing(liveDe, uid, entry.capturedDeCtx)
                TreeOps.relabelRecursive(fs, liveCe, uid, uid, entry.capturedCeCtx)
                TreeOps.relabelRecursive(fs, liveDe, uid, uid, entry.capturedDeCtx)
            }

            val now = System.currentTimeMillis()
            val updated = meta.copy(
                activeSlotId = toId,
                slots = meta.slots.map { slot ->
                    when (slot.id) {
                        toId -> slot.copy(
                            isActive = true,
                            lastKnownUid = if (uid > 10000) uid else slot.lastKnownUid,
                            lastCeContext = entry.capturedCeCtx.ifBlank { slot.lastCeContext },
                            lastDeContext = entry.capturedDeCtx.ifBlank { slot.lastDeContext },
                            lastExtContext = entry.capturedExtCtx.ifBlank { slot.lastExtContext },
                            ceInode = fs.lstat(liveCe).toInode(),
                            deInode = fs.lstat(liveDe).toInode(),
                            extInode = if (entry.swapExt) fs.lstat(liveExt).toInode() else slot.extInode,
                            lastUsedAtMs = now
                        )
                        fromId -> slot.copy(
                            isActive = false,
                            ceInode = fs.lstat(fromCe).toInode(),
                            deInode = fs.lstat(fromDe).toInode(),
                            extInode = if (entry.swapExt) fs.lstat(fromExt).toInode() else slot.extInode
                        )
                        else -> slot.copy(isActive = false)
                    }
                }
            )
            metadataStore.write(updated)
            journalStore.clear()
            return RecoveryReport(
                didRecover = true,
                summary = "Completed interrupted switch for $pkg safely"
            )
        }

        // If a crash happened strictly BETWEEN RENAME_EXCHANGE and moveNoReplace(parkedTo, parkedFrom),
        // `live` currently holds targetInodeBefore and `parkedTo` holds liveInodeBefore while `parkedFrom` does not exist.
        // Swap them back atomically with RENAME_EXCHANGE so no data is ever lost or mixed.
        undoMidExchangeIfNeeded(liveCe, toCe, fromCe, entry.liveCeInodeBefore, entry.targetCeInodeBefore)
        undoMidExchangeIfNeeded(liveDe, toDe, fromDe, entry.liveDeInodeBefore, entry.targetDeInodeBefore)
        if (entry.swapExt) {
            undoMidExchangeIfNeeded(liveExt, toExt, fromExt, entry.liveExtInodeBefore, entry.targetExtInodeBefore)
        }

        // Otherwise ROLL BACK: restore any parked/tmp folders back to live without overwriting!
        quarantineEmptyRecreatedLiveIfNeeded(pkg, "ce", liveCe, entry.liveCeInodeBefore)
        quarantineEmptyRecreatedLiveIfNeeded(pkg, "de", liveDe, entry.liveDeInodeBefore)
        if (entry.swapExt) {
            quarantineEmptyRecreatedLiveIfNeeded(pkg, "ext", liveExt, entry.liveExtInodeBefore)
        }

        // Move back CE
        if (!fs.lstat(liveCe).exists) {
            when {
                entry.ceParked && fs.lstat(fromCeTmp).exists -> moveNoReplace(fromCeTmp, liveCe)
                entry.ceParked && fs.lstat(fromCe).exists -> moveNoReplace(fromCe, liveCe)
            }
        }
        // Move back DE
        if (!fs.lstat(liveDe).exists) {
            when {
                entry.deParked && fs.lstat(fromDeTmp).exists -> moveNoReplace(fromDeTmp, liveDe)
                entry.deParked && fs.lstat(fromDe).exists -> moveNoReplace(fromDe, liveDe)
            }
        }
        // Move back EXT
        if (entry.swapExt && !fs.lstat(liveExt).exists) {
            when {
                entry.extParked && fs.lstat(fromExtTmp).exists -> moveNoReplace(fromExtTmp, liveExt)
                entry.extParked && fs.lstat(fromExt).exists -> moveNoReplace(fromExt, liveExt)
            }
        }

        // If target dir had been moved into live before a rollback, move it back to parked slot!
        rollbackActivatedScopeIfNeeded(liveCe, toCe, fromCeTmp, fromCe, entry.ceActivated, entry.targetCeInodeBefore)
        rollbackActivatedScopeIfNeeded(liveDe, toDe, fromDeTmp, fromDe, entry.deActivated, entry.targetDeInodeBefore)
        if (entry.swapExt) {
            rollbackActivatedScopeIfNeeded(liveExt, toExt, fromExtTmp, fromExt, entry.extActivated, entry.targetExtInodeBefore)
        }

        val uid = resolveUid(pkg, entry.capturedUid)
        if (uid > 10000) {
            if (fs.lstat(liveCe).isDir) TreeOps.relabelRecursive(fs, liveCe, uid, uid, entry.capturedCeCtx)
            if (fs.lstat(liveDe).isDir) TreeOps.relabelRecursive(fs, liveDe, uid, uid, entry.capturedDeCtx)
        }

        metadataStore.write(meta.copy(activeSlotId = fromId))
        journalStore.clear()
        return RecoveryReport(
            didRecover = true,
            summary = "Rolled back interrupted switch for $pkg safely"
        )
    }

    private fun recoverReset(entry: JournalEntry): RecoveryReport {
        val pkg = Validators.validatePackageName(entry.packageName)
        val uid = resolveUid(pkg, entry.capturedUid)
        if (entry.fromSlotId.isNotBlank()) {
            val meta = metadataStore.readOrRebuild(pkg)
            if (meta != null && meta.activeSlotId == entry.fromSlotId && uid > 10000) {
                ensureEmptyDirIfMissing(paths.liveCe(pkg), uid, entry.capturedCeCtx)
                ensureEmptyDirIfMissing(paths.liveDe(pkg), uid, entry.capturedDeCtx)
            }
        }
        return clearAndReport(entry, "Recovered interrupted account reset for $pkg")
    }

    private fun recoverDeleteSlot(entry: JournalEntry): RecoveryReport {
        val pkg = Validators.validatePackageName(entry.packageName)
        val meta = metadataStore.readOrRebuild(pkg)
        if (meta != null && entry.fromSlotId.isNotBlank()) {
            // If slot data is no longer in parked dirs, ensure metadata reflects removal.
            val ceExists = fs.lstat(paths.slotCe(pkg, entry.fromSlotId)).exists
            val deExists = fs.lstat(paths.slotDe(pkg, entry.fromSlotId)).exists
            if (!ceExists && !deExists && entry.fromSlotId != meta.activeSlotId) {
                metadataStore.write(meta.copy(slots = meta.slots.filterNot { it.id == entry.fromSlotId }))
            }
        }
        return clearAndReport(entry, "Recovered interrupted delete for $pkg")
    }

    private fun recoverRemoveApp(entry: JournalEntry): RecoveryReport {
        return clearAndReport(entry, "Recovered interrupted app removal for ${entry.packageName}")
    }

    private fun recoverStagedCopy(entry: JournalEntry): RecoveryReport {
        val pkg = Validators.validatePackageName(entry.packageName)
        val slotId = entry.toSlotId.takeIf { Validators.isValidSlotId(it) }
        if (slotId != null) {
            val cePart = paths.slotCePart(pkg, slotId)
            val dePart = paths.slotDePart(pkg, slotId)
            val extPart = paths.slotExtPart(pkg, slotId)
            if (fs.lstat(cePart).exists) TreeOps.purgeTrashOrPart(fs, cePart, paths)
            if (fs.lstat(dePart).exists) TreeOps.purgeTrashOrPart(fs, dePart, paths)
            if (fs.lstat(extPart).exists) TreeOps.purgeTrashOrPart(fs, extPart, paths)
        }
        return clearAndReport(entry, "Cleaned up incomplete staging folder for $pkg")
    }

    private fun recoverMigration(entry: JournalEntry): RecoveryReport {
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
        val slotId = entry.toSlotId.takeIf { Validators.isValidSlotId(it) }
        if (pkg != null && slotId != null) {
            listOf(
                paths.slotCePart(pkg, slotId),
                paths.slotDePart(pkg, slotId),
                paths.slotExtPart(pkg, slotId)
            ).forEach { part ->
                if (fs.lstat(part).exists) TreeOps.purgeTrashOrPart(fs, part, paths)
            }
        }
        return clearAndReport(entry, "Cleared interrupted migration step (old vault untouched; migration can resume)")
    }

    private fun quarantineEmptyRecreatedLiveIfNeeded(
        pkg: String,
        scope: String,
        livePath: String,
        expectedInode: FileInode?
    ) {
        val st = fs.lstat(livePath)
        if (!st.exists || !st.isDir) return
        val actualInode = st.toInode()
        val isDifferentInode = expectedInode != null && actualInode != expectedInode
        if (isDifferentInode && TreeOps.isDirectoryEffectivelyEmpty(fs, livePath)) {
            val trashId = trashManager.newTrashId()
            trashManager.moveDirToTrash(livePath, scope, trashId, "quarantine")
            val now = System.currentTimeMillis()
            trashManager.writeTrashManifest(
                TrashItem(
                    trashId = trashId,
                    origin = TrashOrigin.QUARANTINED_EMPTY,
                    packageName = pkg,
                    slotId = "",
                    displayName = "Empty $scope folder",
                    hasCe = scope == "ce",
                    hasDe = scope == "de",
                    hasExt = scope == "ext",
                    sizeBytes = 0L,
                    createdAtMs = now,
                    expiresAtMs = now + TrashManager.RETENTION_MS
                )
            )
        }
    }

    private fun finalizeTmpRename(tmpPath: String, finalPath: String, parentDir: String) {
        if (!fs.lstat(tmpPath).exists) return
        if (fs.lstat(finalPath).exists) {
            // Never overwrite! Quarantine tmp instead.
            val trashId = trashManager.newTrashId()
            val scope = when {
                parentDir.startsWith(paths.ceVault) -> "ce"
                parentDir.startsWith(paths.deVault) -> "de"
                else -> "ext"
            }
            trashManager.moveDirToTrash(tmpPath, scope, trashId, "conflict")
            return
        }
        moveNoReplace(tmpPath, finalPath)
        fs.fsyncDir(parentDir)
    }

    private fun undoMidExchangeIfNeeded(
        live: String,
        parkedTo: String,
        parkedFrom: String,
        liveInodeBefore: FileInode?,
        targetInodeBefore: FileInode?
    ) {
        if (liveInodeBefore == null || targetInodeBefore == null) return
        if (fs.lstat(parkedFrom).exists) return
        val liveSt = fs.lstat(live)
        val toSt = fs.lstat(parkedTo)
        if (liveSt.exists && toSt.exists &&
            liveSt.toInode() == targetInodeBefore &&
            toSt.toInode() == liveInodeBefore
        ) {
            val rc = fs.renameAt2(live, parkedTo, FileSystem.RENAME_EXCHANGE)
            if (rc == FileSystem.ERR_OK) {
                fs.fsyncDir(live.substringBeforeLast('/'))
                fs.fsyncDir(parkedTo.substringBeforeLast('/'))
            }
        }
    }

    private fun rollbackActivatedScopeIfNeeded(
        live: String,
        parkedTo: String,
        parkedFromTmp: String,
        parkedFrom: String,
        wasActivated: Boolean,
        targetInodeBefore: FileInode?
    ) {
        if (wasActivated && fs.lstat(live).exists && !fs.lstat(parkedTo).exists) {
            val liveIno = fs.lstat(live).toInode()
            if (targetInodeBefore != null && liveIno == targetInodeBefore) {
                moveNoReplace(live, parkedTo)
                if (fs.lstat(parkedFromTmp).exists) moveNoReplace(parkedFromTmp, live)
                else if (fs.lstat(parkedFrom).exists) moveNoReplace(parkedFrom, live)
            }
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

    private fun ensureEmptyDirIfMissing(path: String, uid: Int, ctx: String) {
        if (fs.lstat(path).exists) return
        if (fs.mkdirSingle(path, 0b111_000_000) == FileSystem.ERR_OK) {
            fs.lchownNoFollow(path, uid, uid)
            if (ctx.isNotBlank()) fs.lsetSelinuxContext(path, ctx)
            fs.fsyncDir(path.substringBeforeLast('/'))
        }
    }

    private fun resolveUid(pkg: String, fallback: Int): Int {
        val fresh = fs.getPackageUid(pkg)
        return if (fresh > 10000) fresh else fallback
    }

    private fun clearAndReport(entry: JournalEntry, message: String): RecoveryReport {
        journalStore.clear()
        return RecoveryReport(didRecover = true, summary = message)
    }
}
