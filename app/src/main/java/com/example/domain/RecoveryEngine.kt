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
        // Only re-enable for non-SWITCH operations here; SWITCH handles safe re-enable
        // strictly after layout verification and BEFORE clearing the journal so a crash
        // after unlinkFile(journal.json) never leaves the target app disabled.
        if (entry.operation != JournalOperation.SWITCH &&
            entry.packageName.isNotBlank() &&
            Validators.isValidPackageName(entry.packageName)
        ) {
            if (entry.wasEnabledBefore && !fs.isPackageEnabled(entry.packageName)) {
                fs.enablePackage(entry.packageName)
            }
        }
        return report
    }

    private enum class ScopeState {
        OLD,
        NEW,
        MID_EXCHANGE,
        PARKED_ONLY,
        UNKNOWN
    }

    private data class ScopeSpec(
        val name: String,
        val live: String,
        val parkedFrom: String,
        val parkedFromTmp: String,
        val parkedTo: String,
        val fromIno: FileInode?,
        val toIno: FileInode?,
        val ctx: String
    )

    private fun recoverSwitch(entry: JournalEntry): RecoveryReport {
        val pkg = Validators.validatePackageName(entry.packageName)
        val fromId = Validators.validateSlotId(entry.fromSlotId)
        val toId = Validators.validateSlotId(entry.toSlotId)
        val meta = metadataStore.readOrRebuild(pkg)
            ?: return RecoveryReport(
                didRecover = false,
                summary = "Recovery paused for $pkg: metadata missing",
                warning = "Journal preserved because vault metadata could not be read or rebuilt."
            )

        if (entry.phase == "LOCKING") {
            if (entry.wasEnabledBefore && !fs.isPackageEnabled(pkg)) {
                fs.enablePackage(pkg)
            }
            val clrRc = journalStore.clear()
            if (clrRc != FileSystem.ERR_OK) {
                return RecoveryReport(
                    didRecover = false,
                    summary = "Could not clear lock journal for $pkg",
                    warning = "Journal clear failed: ${fs.errnoName(clrRc)}"
                )
            }
            return RecoveryReport(didRecover = true, summary = "Recovered interrupted app lock for $pkg")
        }

        // Ensure target is stopped while inspecting and rearranging directories.
        fs.forceStopPackage(pkg)

        val scopes = buildList {
            add(
                ScopeSpec(
                    name = "ce",
                    live = paths.liveCe(pkg),
                    parkedFrom = paths.slotCe(pkg, fromId),
                    parkedFromTmp = paths.slotCeTmp(pkg, fromId),
                    parkedTo = paths.slotCe(pkg, toId),
                    fromIno = if (entry.quarantinedCeTrashId.isNotBlank()) null else entry.liveCeInodeBefore,
                    toIno = entry.targetCeInodeBefore,
                    ctx = entry.capturedCeCtx
                )
            )
            add(
                ScopeSpec(
                    name = "de",
                    live = paths.liveDe(pkg),
                    parkedFrom = paths.slotDe(pkg, fromId),
                    parkedFromTmp = paths.slotDeTmp(pkg, fromId),
                    parkedTo = paths.slotDe(pkg, toId),
                    fromIno = if (entry.quarantinedDeTrashId.isNotBlank()) null else entry.liveDeInodeBefore,
                    toIno = entry.targetDeInodeBefore,
                    ctx = entry.capturedDeCtx
                )
            )
            if (entry.swapExt) {
                add(
                    ScopeSpec(
                        name = "ext",
                        live = paths.liveExt(pkg),
                        parkedFrom = paths.slotExt(pkg, fromId),
                        parkedFromTmp = paths.slotExtTmp(pkg, fromId),
                        parkedTo = paths.slotExt(pkg, toId),
                        fromIno = if (entry.quarantinedExtTrashId.isNotBlank()) null else entry.liveExtInodeBefore,
                        toIno = entry.targetExtInodeBefore,
                        ctx = entry.capturedExtCtx
                    )
                )
            }
        }

        val initialStates = scopes.associateWith { classifyScope(it) }
        val unknownScopes = initialStates.filterValues { it == ScopeState.UNKNOWN }.keys
        if (unknownScopes.isNotEmpty()) {
            val names = unknownScopes.joinToString(", ") { it.name.uppercase() }
            return RecoveryReport(
                didRecover = false,
                summary = "Recovery paused for $pkg",
                warning = "Unexpected folder layout detected for scope(s): $names. Journal preserved so no data is lost."
            )
        }

        val allNew = scopes.all { s ->
            val st = initialStates[s]
            st == ScopeState.NEW || (s.fromIno == null && s.toIno == null && st == ScopeState.OLD)
        }
        val postActivationPhase = entry.phase in setOf("ACTIVATED", "LABELED", "VERIFIED", "COMMITTED")
        val rollForward = postActivationPhase || allNew

        val uid = resolveUid(pkg, entry.capturedUid)

        if (rollForward) {
            for (s in scopes) {
                if (!rollForwardScope(pkg, s, uid)) {
                    return RecoveryReport(
                        didRecover = false,
                        summary = "Recovery paused for $pkg",
                        warning = "Could not complete roll-forward for ${s.name.uppercase()}. Journal preserved."
                    )
                }
            }

            // Strictly verify every single scope matches NEW before touching metadata or clearing journal.
            val unverified = scopes.filterNot { isVerifiedNew(it) }
            if (unverified.isNotEmpty()) {
                val names = unverified.joinToString(", ") { it.name.uppercase() }
                return RecoveryReport(
                    didRecover = false,
                    summary = "Recovery verification failed for $pkg",
                    warning = "Post-switch layout could not be verified for: $names. Journal preserved."
                )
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
                            ceInode = fs.lstat(paths.liveCe(pkg)).toInode(),
                            deInode = fs.lstat(paths.liveDe(pkg)).toInode(),
                            extInode = if (entry.swapExt) fs.lstat(paths.liveExt(pkg)).toInode() else slot.extInode,
                            lastUsedAtMs = now
                        )
                        fromId -> slot.copy(
                            isActive = false,
                            ceInode = fs.lstat(paths.slotCe(pkg, fromId)).toInode(),
                            deInode = fs.lstat(paths.slotDe(pkg, fromId)).toInode(),
                            extInode = if (entry.swapExt) fs.lstat(paths.slotExt(pkg, fromId)).toInode() else slot.extInode
                        )
                        else -> slot.copy(isActive = false)
                    }
                }
            )
            val metaRc = metadataStore.write(updated)
            if (metaRc != FileSystem.ERR_OK) {
                return RecoveryReport(
                    didRecover = false,
                    summary = "Could not save recovered metadata for $pkg",
                    warning = "Metadata write failed (${fs.errnoName(metaRc)}). Journal preserved."
                )
            }
            if (entry.wasEnabledBefore && !fs.isPackageEnabled(pkg)) {
                fs.enablePackage(pkg)
            }
            val clrRc = journalStore.clear()
            if (clrRc != FileSystem.ERR_OK) {
                return RecoveryReport(
                    didRecover = false,
                    summary = "Could not clear recovery journal for $pkg",
                    warning = "Journal clear failed (${fs.errnoName(clrRc)})."
                )
            }
            return RecoveryReport(
                didRecover = true,
                summary = "Completed interrupted switch for $pkg safely"
            )
        }

        // ROLL BACK every scope strictly back to OLD based on actual device+inode.
        for (s in scopes) {
            if (!rollbackScope(pkg, s, uid)) {
                return RecoveryReport(
                    didRecover = false,
                    summary = "Recovery paused for $pkg",
                    warning = "Could not restore ${s.name.uppercase()} to its original state. Journal preserved."
                )
            }
        }

        // Strictly verify every single scope matches OLD before touching metadata or clearing journal.
        val unverified = scopes.filterNot { isVerifiedOld(it) }
        if (unverified.isNotEmpty()) {
            val names = unverified.joinToString(", ") { it.name.uppercase() }
            return RecoveryReport(
                didRecover = false,
                summary = "Recovery verification failed for $pkg",
                warning = "Pre-switch layout could not be verified for: $names. Journal preserved."
            )
        }

        val restoredMeta = meta.copy(
            activeSlotId = fromId,
            slots = meta.slots.map { slot ->
                when (slot.id) {
                    fromId -> slot.copy(
                        isActive = true,
                        ceInode = fs.lstat(paths.liveCe(pkg)).toInode(),
                        deInode = fs.lstat(paths.liveDe(pkg)).toInode(),
                        extInode = if (entry.swapExt) fs.lstat(paths.liveExt(pkg)).toInode() else slot.extInode
                    )
                    toId -> slot.copy(
                        isActive = false,
                        ceInode = fs.lstat(paths.slotCe(pkg, toId)).toInode(),
                        deInode = fs.lstat(paths.slotDe(pkg, toId)).toInode(),
                        extInode = if (entry.swapExt) fs.lstat(paths.slotExt(pkg, toId)).toInode() else slot.extInode
                    )
                    else -> slot.copy(isActive = false)
                }
            }
        )
        val metaRc = metadataStore.write(restoredMeta)
        if (metaRc != FileSystem.ERR_OK) {
            return RecoveryReport(
                didRecover = false,
                summary = "Could not save restored metadata for $pkg",
                warning = "Metadata write failed (${fs.errnoName(metaRc)}). Journal preserved."
            )
        }
        if (entry.wasEnabledBefore && !fs.isPackageEnabled(pkg)) {
            fs.enablePackage(pkg)
        }
        val clrRc = journalStore.clear()
        if (clrRc != FileSystem.ERR_OK) {
            return RecoveryReport(
                didRecover = false,
                summary = "Could not clear recovery journal for $pkg",
                warning = "Journal clear failed (${fs.errnoName(clrRc)})."
            )
        }
        return RecoveryReport(
            didRecover = true,
            summary = "Rolled back interrupted switch for $pkg safely"
        )
    }

    private fun classifyScope(s: ScopeSpec): ScopeState {
        val liveSt = fs.lstat(s.live)
        val fromSt = fs.lstat(s.parkedFrom)
        val tmpSt = fs.lstat(s.parkedFromTmp)
        val toSt = fs.lstat(s.parkedTo)

        // Never follow or accept symlinks anywhere in a switch scope.
        if (liveSt.isSymlink || fromSt.isSymlink || tmpSt.isSymlink || toSt.isSymlink) {
            return ScopeState.UNKNOWN
        }
        // Reject conflicting parkedFrom & parkedFromTmp existing simultaneously.
        if (fromSt.exists && tmpSt.exists) {
            return ScopeState.UNKNOWN
        }
        // Any existing path must be a directory.
        if ((liveSt.exists && !liveSt.isDir) ||
            (fromSt.exists && !fromSt.isDir) ||
            (tmpSt.exists && !tmpSt.isDir) ||
            (toSt.exists && !toSt.isDir)
        ) {
            return ScopeState.UNKNOWN
        }

        val liveIno = liveSt.toInode()
        val fromParkedIno = fromSt.toInode()
        val tmpIno = tmpSt.toInode()
        val toParkedIno = toSt.toInode()
        val anyFromParked = fromSt.exists || tmpSt.exists
        val hasFromAtParked = s.fromIno != null &&
            ((fromParkedIno == s.fromIno && !tmpSt.exists) || (tmpIno == s.fromIno && !fromSt.exists))

        fun liveIsAbsentOrEmptyForeign(): Boolean {
            if (!liveSt.exists) return true
            return liveSt.isDir &&
                liveIno != s.fromIno &&
                liveIno != s.toIno &&
                TreeOps.isDirectoryEffectivelyEmpty(fs, s.live)
        }

        val fromIno = s.fromIno
        val toIno = s.toIno
        return when {
            fromIno != null && toIno != null -> when {
                liveIno == fromIno && toParkedIno == toIno && !anyFromParked -> ScopeState.OLD
                liveIno == toIno && hasFromAtParked && !toSt.exists -> ScopeState.NEW
                liveIno == toIno && toParkedIno == fromIno && !anyFromParked -> ScopeState.MID_EXCHANGE
                hasFromAtParked && toParkedIno == toIno && liveIsAbsentOrEmptyForeign() -> ScopeState.PARKED_ONLY
                else -> ScopeState.UNKNOWN
            }
            fromIno != null && toIno == null -> when {
                liveIno == fromIno && !anyFromParked && !toSt.exists -> ScopeState.OLD
                hasFromAtParked && !toSt.exists && liveSt.isDir && liveIno != fromIno -> ScopeState.NEW
                hasFromAtParked && !toSt.exists && !liveSt.exists -> ScopeState.PARKED_ONLY
                else -> ScopeState.UNKNOWN
            }
            fromIno == null && toIno != null -> when {
                toParkedIno == toIno && !anyFromParked && liveIsAbsentOrEmptyForeign() -> ScopeState.OLD
                liveIno == toIno && !toSt.exists && !anyFromParked -> ScopeState.NEW
                else -> ScopeState.UNKNOWN
            }
            else -> when {
                !anyFromParked && !toSt.exists &&
                    (!liveSt.exists || (liveSt.isDir && TreeOps.isDirectoryEffectivelyEmpty(fs, s.live))) -> ScopeState.OLD
                else -> ScopeState.UNKNOWN
            }
        }
    }

    private fun isVerifiedOld(s: ScopeSpec): Boolean {
        val liveSt = fs.lstat(s.live)
        val fromSt = fs.lstat(s.parkedFrom)
        val tmpSt = fs.lstat(s.parkedFromTmp)
        val toSt = fs.lstat(s.parkedTo)
        if (liveSt.isSymlink || fromSt.isSymlink || tmpSt.isSymlink || toSt.isSymlink) return false
        if (fromSt.exists || tmpSt.exists) return false

        val fromOk = if (s.fromIno != null) {
            liveSt.isDir && liveSt.toInode() == s.fromIno
        } else {
            !liveSt.exists || (liveSt.isDir && liveSt.toInode() != s.toIno && TreeOps.isDirectoryEffectivelyEmpty(fs, s.live))
        }
        val toOk = if (s.toIno != null) {
            toSt.isDir && toSt.toInode() == s.toIno
        } else {
            !toSt.exists
        }
        return fromOk && toOk
    }

    private fun isVerifiedNew(s: ScopeSpec): Boolean {
        val liveSt = fs.lstat(s.live)
        val fromSt = fs.lstat(s.parkedFrom)
        val tmpSt = fs.lstat(s.parkedFromTmp)
        val toSt = fs.lstat(s.parkedTo)
        if (liveSt.isSymlink || fromSt.isSymlink || tmpSt.isSymlink || toSt.isSymlink) return false
        if (tmpSt.exists || toSt.exists) return false

        val fromOk = if (s.fromIno != null) {
            fromSt.isDir && fromSt.toInode() == s.fromIno
        } else {
            !fromSt.exists
        }
        val toOk = if (s.toIno != null) {
            liveSt.isDir && liveSt.toInode() == s.toIno
        } else {
            !liveSt.exists || (liveSt.isDir && liveSt.toInode() != s.fromIno)
        }
        return fromOk && toOk
    }

    private fun rollbackScope(pkg: String, s: ScopeSpec, uid: Int): Boolean {
        when (classifyScope(s)) {
            ScopeState.OLD -> Unit
            ScopeState.MID_EXCHANGE -> {
                val rc = fs.renameAt2(s.live, s.parkedTo, FileSystem.RENAME_EXCHANGE)
                if (rc != FileSystem.ERR_OK) return false
                fsyncParentOf(s.live)
                fsyncParentOf(s.parkedTo)
            }
            ScopeState.PARKED_ONLY -> {
                if (fs.lstat(s.live).exists) {
                    if (!quarantineEmptyRecreatedLiveIfNeeded(pkg, s.name, s.live, s.fromIno, s.toIno)) {
                        return false
                    }
                    if (fs.lstat(s.live).exists) return false
                }
                val src = if (fs.lstat(s.parkedFromTmp).exists) s.parkedFromTmp else s.parkedFrom
                val rc = moveNoReplace(src, s.live)
                if (rc != FileSystem.ERR_OK) return false
                fsyncParentOf(s.live)
                fsyncParentOf(src)
            }
            ScopeState.NEW -> {
                if (s.fromIno != null && s.toIno != null) {
                    val mvTo = moveNoReplace(s.live, s.parkedTo)
                    if (mvTo != FileSystem.ERR_OK) return false
                    fsyncParentOf(s.parkedTo)
                    val src = if (fs.lstat(s.parkedFromTmp).exists) s.parkedFromTmp else s.parkedFrom
                    val mvFrom = moveNoReplace(src, s.live)
                    if (mvFrom != FileSystem.ERR_OK) return false
                    fsyncParentOf(s.live)
                    fsyncParentOf(src)
                } else if (s.fromIno != null && s.toIno == null) {
                    if (fs.lstat(s.live).exists) {
                        if (!quarantineEmptyRecreatedLiveIfNeeded(pkg, s.name, s.live, s.fromIno, s.toIno)) {
                            return false
                        }
                        if (fs.lstat(s.live).exists) return false
                    }
                    val src = if (fs.lstat(s.parkedFromTmp).exists) s.parkedFromTmp else s.parkedFrom
                    val mvFrom = moveNoReplace(src, s.live)
                    if (mvFrom != FileSystem.ERR_OK) return false
                    fsyncParentOf(s.live)
                    fsyncParentOf(src)
                } else if (s.fromIno == null && s.toIno != null) {
                    val mvTo = moveNoReplace(s.live, s.parkedTo)
                    if (mvTo != FileSystem.ERR_OK) return false
                    fsyncParentOf(s.parkedTo)
                }
            }
            ScopeState.UNKNOWN -> return false
        }

        if (!isVerifiedOld(s)) return false
        relabelLiveIfNeeded(s, uid)
        return true
    }

    private fun rollForwardScope(pkg: String, s: ScopeSpec, uid: Int): Boolean {
        when (classifyScope(s)) {
            ScopeState.NEW -> {
                if (!finalizeTmpRename(s.parkedFromTmp, s.parkedFrom, s.parkedFrom.substringBeforeLast('/'))) {
                    return false
                }
                if (s.toIno == null && uid > 10000 && s.name != "ext") {
                    ensureEmptyDirIfMissing(s.live, uid, s.ctx)
                }
            }
            ScopeState.MID_EXCHANGE -> {
                val mvRc = moveNoReplace(s.parkedTo, s.parkedFrom)
                if (mvRc != FileSystem.ERR_OK) return false
                fsyncParentOf(s.parkedFrom)
                fsyncParentOf(s.parkedTo)
            }
            ScopeState.PARKED_ONLY -> {
                if (!finalizeTmpRename(s.parkedFromTmp, s.parkedFrom, s.parkedFrom.substringBeforeLast('/'))) {
                    return false
                }
                if (s.toIno != null) {
                    if (fs.lstat(s.live).exists) {
                        if (!quarantineEmptyRecreatedLiveIfNeeded(pkg, s.name, s.live, s.fromIno, s.toIno)) {
                            return false
                        }
                        if (fs.lstat(s.live).exists) return false
                    }
                    val mvRc = moveNoReplace(s.parkedTo, s.live)
                    if (mvRc != FileSystem.ERR_OK) return false
                    fsyncParentOf(s.live)
                    fsyncParentOf(s.parkedTo)
                } else if (uid > 10000 && s.name != "ext") {
                    ensureEmptyDirIfMissing(s.live, uid, s.ctx)
                }
            }
            ScopeState.OLD -> {
                if (s.fromIno == null && s.toIno != null) {
                    if (fs.lstat(s.live).exists) {
                        if (!quarantineEmptyRecreatedLiveIfNeeded(pkg, s.name, s.live, s.fromIno, s.toIno)) {
                            return false
                        }
                        if (fs.lstat(s.live).exists) return false
                    }
                    val mvRc = moveNoReplace(s.parkedTo, s.live)
                    if (mvRc != FileSystem.ERR_OK) return false
                    fsyncParentOf(s.live)
                    fsyncParentOf(s.parkedTo)
                } else if (s.fromIno == null && s.toIno == null) {
                    if (uid > 10000 && s.name != "ext") {
                        ensureEmptyDirIfMissing(s.live, uid, s.ctx)
                    }
                } else {
                    return false
                }
            }
            ScopeState.UNKNOWN -> return false
        }

        if (!isVerifiedNew(s)) return false
        relabelLiveIfNeeded(s, uid)
        return true
    }

    private fun relabelLiveIfNeeded(s: ScopeSpec, uid: Int) {
        if (uid <= 10000 || s.name == "ext") return
        val st = fs.lstat(s.live)
        if (!st.isDir) return
        val needsRelabel = st.uid != uid || (s.ctx.isNotBlank() && fs.getSelinuxContext(s.live) != s.ctx)
        if (needsRelabel) {
            TreeOps.relabelRecursive(fs, s.live, uid, uid, s.ctx)
        }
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
        fromInode: FileInode?,
        toInode: FileInode?
    ): Boolean {
        val st = fs.lstat(livePath)
        if (!st.exists) return true
        if (!st.isDir) return false
        val actualInode = st.toInode()
        // Never quarantine either the source or the target account directory.
        if (actualInode == fromInode || actualInode == toInode) return false
        if (!TreeOps.isDirectoryEffectivelyEmpty(fs, livePath)) return false

        val trashId = trashManager.newTrashId()
        val mvRc = trashManager.moveDirToTrash(livePath, scope, trashId, "quarantine")
        if (mvRc != FileSystem.ERR_OK) return false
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
        return true
    }

    private fun finalizeTmpRename(tmpPath: String, finalPath: String, parentDir: String): Boolean {
        if (!fs.lstat(tmpPath).exists) return true
        if (fs.lstat(finalPath).exists) {
            // Never overwrite conflicting directories.
            return false
        }
        val rc = moveNoReplace(tmpPath, finalPath)
        if (rc != FileSystem.ERR_OK) return false
        fs.fsyncDir(parentDir)
        return true
    }

    private fun moveNoReplace(src: String, dst: String): Int {
        if (fs.lstat(dst).exists) return FileSystem.ERR_EEXIST
        val rc = fs.renameAt2(src, dst, FileSystem.RENAME_NOREPLACE)
        if (rc == FileSystem.ERR_ENOSYS || rc == FileSystem.ERR_EINVAL) {
            return fs.renamePlain(src, dst)
        }
        return rc
    }

    private fun fsyncParentOf(path: String) {
        val parent = path.substringBeforeLast('/')
        if (parent.isNotEmpty()) fs.fsyncDir(parent)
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
