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
        val warning: String? = null,
        val recoveryNeeded: Boolean = false,
        val diagnosticReport: String? = null
    )

    /**
     * One central guard for every vault-mutating entry point.
     * MUST be called while the caller holds the global vault lock.
     *
     * Runs recovery first. If the journal file still exists afterwards (including when
     * recovery paused or the journal is corrupt/unreadable), aborts immediately with a
     * "Recovery needed" [EngineResult.Err] containing a copyable [diagnosticReport].
     */
    fun ensureSafeToProceed(): EngineResult<RecoveryReport> {
        val report = recoverIfNeeded()
        val after = journalStore.inspect()
        if (after !is JournalStore.JournalReadResult.Absent || report.recoveryNeeded) {
            val diag = report.diagnosticReport ?: buildDiagnosticReport(
                summary = report.summary,
                warning = report.warning,
                inspection = after
            )
            return EngineResult.Err(
                title = "Recovery needed",
                detail = report.warning?.takeIf { it.isNotBlank() }
                    ?: report.summary.ifBlank { "An unfinished or corrupt recovery journal is still present." },
                nextStep = "No changes were made. Copy the diagnostic report in Diagnostics before retrying.",
                errno = FileSystem.ERR_EEXIST,
                diagnosticReport = diag
            )
        }
        return EngineResult.Ok(report)
    }

    /**
     * MUST be called while the caller holds the global vault lock.
     */
    fun recoverIfNeeded(): RecoveryReport {
        val entry = when (val inspection = journalStore.inspect()) {
            JournalStore.JournalReadResult.Absent ->
                return RecoveryReport(didRecover = false, summary = "No recovery needed")
            is JournalStore.JournalReadResult.UnreadableOrCorrupt -> {
                val summary = "Recovery needed: journal is unreadable or corrupt"
                val warning = "${inspection.reason}. Journal preserved so no folders or metadata are modified."
                return RecoveryReport(
                    didRecover = false,
                    summary = summary,
                    warning = warning,
                    recoveryNeeded = true,
                    diagnosticReport = buildDiagnosticReport(summary, warning, inspection)
                )
            }
            is JournalStore.JournalReadResult.Valid -> inspection.entry
        }

        val rawReport = when (entry.operation) {
            JournalOperation.SWITCH -> recoverSwitch(entry)
            JournalOperation.RESET -> recoverReset(entry)
            JournalOperation.DELETE_SLOT -> recoverDeleteSlot(entry)
            JournalOperation.REMOVE_APP -> recoverRemoveApp(entry)
            JournalOperation.DUPLICATE,
            JournalOperation.RESTORE -> recoverStagedCopy(entry)
            JournalOperation.MIGRATE -> recoverMigration(entry)
        }
        val after = journalStore.inspect()
        val stillPresent = after !is JournalStore.JournalReadResult.Absent

        return if (stillPresent) {
            val diag = rawReport.diagnosticReport ?: buildDiagnosticReport(
                summary = rawReport.summary,
                warning = rawReport.warning,
                inspection = after
            )
            rawReport.copy(
                didRecover = false,
                recoveryNeeded = true,
                diagnosticReport = diag
            )
        } else {
            rawReport
        }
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
        if (entry.switchMode == SwitchEngineMode.BIND_MOUNT) {
            return recoverBindMountSwitch(entry)
        }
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

    private fun recoverBindMountSwitch(entry: JournalEntry): RecoveryReport {
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
            ?: return pauseReport(entry.packageName, "Invalid package name in BIND_MOUNT SWITCH journal.")
        val toId = entry.toSlotId.takeIf { Validators.isValidSlotId(it) }
            ?: return pauseReport(pkg, "Invalid target slot ID in BIND_MOUNT SWITCH journal.")
        val meta = metadataStore.readOrRebuild(pkg)
            ?: return pauseReport(pkg, "Vault metadata missing for $pkg during bind-mount recovery.")

        if (entry.phase == "LOCKING") {
            return clearAndReport(entry, "Recovered interrupted bind-mount lock for $pkg")
        }

        val liveCe = paths.liveCe(pkg)
        val liveDe = paths.liveDe(pkg)
        val liveExt = paths.liveExt(pkg)

        if (meta.activeSlotId == toId && toId != "main") {
            val toCeIno = fs.lstat(paths.bindSlotCe(pkg, toId)).toInode()
            val toDeIno = fs.lstat(paths.bindSlotDe(pkg, toId)).toInode()
            val zygCe = fs.statInZygote(liveCe).toInode()
            val zygDe = fs.statInZygote(liveDe).toInode()
            if (toCeIno != null && toDeIno != null && zygCe == toCeIno && zygDe == toDeIno) {
                return clearAndReport(entry, "Verified completed bind-mount switch for $pkg")
            }
        }

        fs.forceStopPackage(pkg)
        fs.unmountNamespaces(liveExt, includeDataAlias = false, includeExtTargets = true)
        fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
        val unCe = fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)
        if (unCe != FileSystem.ERR_OK) {
            return pauseReport(pkg, "Could not unmount bind mount during recovery (${fs.errnoName(unCe)}).")
        }

        val expectedCeIno = fs.lstat(liveCe).toInode()
        val expectedDeIno = fs.lstat(liveDe).toInode()
        val zygCeAfter = fs.statInZygote(liveCe).toInode()
        val zygDeAfter = fs.statInZygote(liveDe).toInode()
        val stillMountedSecondary = meta.slots.any { slot ->
            slot.id != "main" && (
                fs.lstat(paths.bindSlotCe(pkg, slot.id)).toInode() == zygCeAfter ||
                    fs.lstat(paths.bindSlotDe(pkg, slot.id)).toInode() == zygDeAfter
                )
        }
        if (expectedCeIno == null || expectedDeIno == null ||
            zygCeAfter != expectedCeIno || zygDeAfter != expectedDeIno ||
            stillMountedSecondary
        ) {
            return pauseReport(pkg, "Zygote namespace did not revert cleanly to Main after unmount.")
        }

        val syncedMeta = meta.copy(
            activeSlotId = "main",
            slots = meta.slots.map { it.copy(isActive = it.id == "main") }
        )
        val metaRc = metadataStore.write(syncedMeta)
        if (metaRc != FileSystem.ERR_OK) {
            return pauseReport(pkg, "Could not save Main state to metadata (${fs.errnoName(metaRc)}).")
        }
        return clearAndReport(entry, "Restored $pkg safely to Main account")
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

    private fun pauseReport(pkg: String, warning: String): RecoveryReport =
        RecoveryReport(
            didRecover = false,
            summary = "Recovery paused for $pkg",
            warning = "$warning Journal preserved.",
            recoveryNeeded = true
        )

    private fun recoverReset(entry: JournalEntry): RecoveryReport {
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
            ?: return pauseReport(entry.packageName, "Invalid package name in RESET journal.")
        val slotId = entry.fromSlotId.takeIf { Validators.isValidSlotId(it) }
            ?: return pauseReport(pkg, "Invalid slot ID in RESET journal.")
        val trashId = runCatching { Validators.validateTrashId(entry.trashId) }.getOrNull()
            ?: return pauseReport(pkg, "Missing or invalid trashId in RESET journal.")

        val meta = metadataStore.readOrRebuild(pkg)
            ?: return pauseReport(pkg, "Vault metadata missing for $pkg during RESET recovery.")
        val slot = meta.slots.firstOrNull { it.id == slotId }
            ?: return pauseReport(pkg, "Account slot '$slotId' missing from metadata during RESET recovery.")

        if (entry.switchMode == SwitchEngineMode.BIND_MOUNT && slotId != "main") {
            val wasMounted = entry.phase == "RESET_ACTIVE"
            val liveCe = paths.liveCe(pkg)
            val liveDe = paths.liveDe(pkg)
            val liveExt = paths.liveExt(pkg)
            if (wasMounted) {
                fs.forceStopPackage(pkg)
                fs.unmountNamespaces(liveExt, includeDataAlias = false, includeExtTargets = true)
                fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
                val unCe = fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)
                if (unCe != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not unmount active slot during RESET recovery (${fs.errnoName(unCe)}).")
                }
            }
            val slotRoot = paths.bindSlotRoot(pkg, slotId)
            val trashSlot = "${paths.bindTrashDir(trashId)}/slot"
            val srcSt = fs.lstat(slotRoot)
            val trashSt = fs.lstat(trashSlot)
            if (srcSt.isSymlink || trashSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in bind-vault slot during RESET recovery.")
            }
            if ((srcSt.exists && !srcSt.isDir) || (trashSt.exists && !trashSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in bind-vault slot during RESET recovery.")
            }
            val origIno = entry.liveCeInodeBefore
            if (origIno != null) {
                val atSrc = srcSt.isDir && srcSt.toInode() == origIno
                val atTrash = trashSt.isDir && trashSt.toInode() == origIno
                when {
                    atSrc && !trashSt.exists -> {
                        val rc = trashManager.moveDirToTrash(slotRoot, "bind_slot", trashId, "slot")
                        if (rc != FileSystem.ERR_OK) {
                            return pauseReport(pkg, "Could not move slot to Trash (${fs.errnoName(rc)}).")
                        }
                    }
                    atTrash && !srcSt.exists -> Unit
                    else -> return pauseReport(pkg, "Unexpected bind-vault folder layout during RESET recovery (expected inode $origIno).")
                }
            } else if (srcSt.exists || trashSt.exists) {
                return pauseReport(pkg, "Unexpected bind-vault folder during RESET recovery.")
            }
            val trashSlotAfter = fs.lstat(trashSlot)
            if (trashSlotAfter.isDir && !fs.lstat(paths.bindTrashManifest(trashId)).isFile) {
                val now = System.currentTimeMillis()
                val mRc = trashManager.writeTrashManifest(
                    TrashItem(
                        trashId = trashId,
                        origin = TrashOrigin.RESET_DATA,
                        packageName = pkg,
                        slotId = slotId,
                        displayName = "${slot.name} (reset)",
                        hasCe = fs.lstat("$trashSlot/ce").isDir,
                        hasDe = fs.lstat("$trashSlot/de").isDir,
                        hasExt = fs.lstat("$trashSlot/ext").isDir,
                        sizeBytes = TreeOps.computeDirSize(fs, paths.bindTrashDir(trashId)),
                        createdAtMs = now,
                        expiresAtMs = now + TrashManager.RETENTION_MS,
                        isBindVault = true
                    )
                )
                if (mRc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not write bind Trash manifest (${fs.errnoName(mRc)}) during RESET recovery.")
                }
            }
            if (fs.lstat(slotRoot).exists) {
                return pauseReport(pkg, "Verification failed: bind slot folder still exists after RESET recovery.")
            }
            if (origIno != null && (!trashSlotAfter.isDir || trashSlotAfter.toInode() != origIno || !fs.lstat(paths.bindTrashManifest(trashId)).isFile)) {
                return pauseReport(pkg, "Verification failed: bind slot data or Trash manifest missing after RESET.")
            }
            if (wasMounted) {
                val zCe = fs.statInZygote(liveCe).toInode()
                val zDe = fs.statInZygote(liveDe).toInode()
                if (zCe != fs.lstat(liveCe).toInode() || zDe != fs.lstat(liveDe).toInode()) {
                    return pauseReport(pkg, "Verification failed: Zygote namespace did not revert to Main during RESET recovery.")
                }
            }
            val newActiveId = if (wasMounted) "main" else meta.activeSlotId
            val metaRc = metadataStore.write(
                meta.copy(
                    activeSlotId = newActiveId,
                    slots = meta.slots.map {
                        when (it.id) {
                            slotId -> it.copy(isActive = false, cachedSizeBytes = 0L, ceInode = null, deInode = null, extInode = null)
                            newActiveId -> it.copy(isActive = true)
                            else -> it.copy(isActive = false)
                        }
                    }
                )
            )
            if (metaRc != FileSystem.ERR_OK) {
                return pauseReport(pkg, "Could not update metadata (${fs.errnoName(metaRc)}) during RESET recovery.")
            }
            return clearAndReport(entry, "Recovered interrupted account reset for $pkg")
        }

        val isActive = when (entry.phase) {
            "RESET_ACTIVE" -> true
            "RESET_PARKED" -> false
            else -> meta.activeSlotId == slotId
        }
        if (isActive) {
            fs.forceStopPackage(pkg)
        }
        val uid = resolveUid(pkg, entry.capturedUid)

        data class ResetScope(
            val scope: String,
            val srcPath: String,
            val trashDataPath: String,
            val origIno: FileInode?
        )

        val scopes = buildList {
            add(
                ResetScope(
                    "ce",
                    if (isActive) paths.liveCe(pkg) else paths.slotCe(pkg, slotId),
                    "${paths.trashDirCe(trashId)}/data",
                    entry.liveCeInodeBefore
                )
            )
            add(
                ResetScope(
                    "de",
                    if (isActive) paths.liveDe(pkg) else paths.slotDe(pkg, slotId),
                    "${paths.trashDirDe(trashId)}/data",
                    entry.liveDeInodeBefore
                )
            )
            if (entry.swapExt) {
                add(
                    ResetScope(
                        "ext",
                        if (isActive) paths.liveExt(pkg) else paths.slotExt(pkg, slotId),
                        "${paths.trashDirExt(trashId)}/data",
                        entry.liveExtInodeBefore
                    )
                )
            }
        }

        // 1. Validate current layout and finish moving any remaining original dirs to Trash.
        for (s in scopes) {
            val srcSt = fs.lstat(s.srcPath)
            val trashSt = fs.lstat(s.trashDataPath)
            if (srcSt.isSymlink || trashSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in ${s.scope.uppercase()} during RESET recovery.")
            }
            if ((srcSt.exists && !srcSt.isDir) || (trashSt.exists && !trashSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in ${s.scope.uppercase()} during RESET recovery.")
            }
            val origIno = s.origIno
            if (origIno != null) {
                val atSrc = srcSt.isDir && srcSt.toInode() == origIno
                val atTrash = trashSt.isDir && trashSt.toInode() == origIno
                when {
                    atSrc && !trashSt.exists -> {
                        val rc = trashManager.moveDirToTrash(s.srcPath, s.scope, trashId, "data")
                        if (rc != FileSystem.ERR_OK) {
                            return pauseReport(pkg, "Could not move ${s.scope.uppercase()} to Trash (${fs.errnoName(rc)}).")
                        }
                    }
                    atTrash && (!srcSt.exists || (isActive && srcSt.isDir && srcSt.toInode() != origIno)) -> Unit
                    else -> return pauseReport(
                        pkg,
                        "Unexpected ${s.scope.uppercase()} folder layout during RESET recovery (expected inode $origIno)."
                    )
                }
            } else {
                if (trashSt.exists) {
                    return pauseReport(pkg, "Unexpected Trash folder in ${s.scope.uppercase()} during RESET recovery.")
                }
                if (!isActive && srcSt.exists) {
                    return pauseReport(pkg, "Unexpected parked folder in ${s.scope.uppercase()} during RESET recovery.")
                }
            }
        }

        // 2. For active account reset, ensure fresh empty live CE & DE dirs exist with proper owner/context.
        if (isActive && uid > 10000) {
            if (!ensureEmptyDirIfMissing(paths.liveCe(pkg), uid, entry.capturedCeCtx)) {
                return pauseReport(pkg, "Could not recreate empty live CE directory during RESET recovery.")
            }
            if (!ensureEmptyDirIfMissing(paths.liveDe(pkg), uid, entry.capturedDeCtx)) {
                return pauseReport(pkg, "Could not recreate empty live DE directory during RESET recovery.")
            }
        }

        // 3. Ensure Trash manifest exists whenever any scope was moved to Trash.
        val hasTrashCe = fs.lstat("${paths.trashDirCe(trashId)}/data").isDir
        val hasTrashDe = fs.lstat("${paths.trashDirDe(trashId)}/data").isDir
        val hasTrashExt = fs.lstat("${paths.trashDirExt(trashId)}/data").isDir
        val anyTrashed = hasTrashCe || hasTrashDe || hasTrashExt
        if (anyTrashed && !fs.lstat(paths.trashManifest(trashId)).isFile) {
            val now = System.currentTimeMillis()
            val mRc = trashManager.writeTrashManifest(
                TrashItem(
                    trashId = trashId,
                    origin = TrashOrigin.RESET_DATA,
                    packageName = pkg,
                    slotId = slotId,
                    displayName = "${slot.name} (reset)",
                    hasCe = hasTrashCe,
                    hasDe = hasTrashDe,
                    hasExt = hasTrashExt,
                    sizeBytes = TreeOps.computeDirSize(fs, paths.trashDirCe(trashId)) +
                        TreeOps.computeDirSize(fs, paths.trashDirDe(trashId)) +
                        TreeOps.computeDirSize(fs, paths.trashDirExt(trashId)),
                    createdAtMs = now,
                    expiresAtMs = now + TrashManager.RETENTION_MS
                )
            )
            if (mRc != FileSystem.ERR_OK) {
                return pauseReport(pkg, "Could not write Trash manifest (${fs.errnoName(mRc)}) during RESET recovery.")
            }
        }

        // 4. Strictly verify final RESET layout before touching metadata or clearing journal.
        for (s in scopes) {
            val srcSt = fs.lstat(s.srcPath)
            val trashSt = fs.lstat(s.trashDataPath)
            if (srcSt.isSymlink || trashSt.isSymlink) {
                return pauseReport(pkg, "Verification failed: symlink in ${s.scope.uppercase()} after RESET recovery.")
            }
            if (s.origIno != null) {
                if (!trashSt.isDir || trashSt.toInode() != s.origIno) {
                    return pauseReport(pkg, "Verification failed: ${s.scope.uppercase()} original data not verified in Trash.")
                }
                if (srcSt.exists && srcSt.toInode() == s.origIno) {
                    return pauseReport(pkg, "Verification failed: ${s.scope.uppercase()} still holds pre-reset folder.")
                }
            }
            if (!isActive && srcSt.exists) {
                return pauseReport(pkg, "Verification failed: parked ${s.scope.uppercase()} folder still exists after RESET.")
            }
        }
        if (isActive && uid > 10000) {
            val ceNow = fs.lstat(paths.liveCe(pkg))
            val deNow = fs.lstat(paths.liveDe(pkg))
            if (!ceNow.isDir || !deNow.isDir) {
                return pauseReport(pkg, "Verification failed: fresh live CE/DE directory missing after RESET.")
            }
            if (entry.liveCeInodeBefore != null && ceNow.toInode() == entry.liveCeInodeBefore) {
                return pauseReport(pkg, "Verification failed: live CE still has pre-reset inode.")
            }
            if (entry.liveDeInodeBefore != null && deNow.toInode() == entry.liveDeInodeBefore) {
                return pauseReport(pkg, "Verification failed: live DE still has pre-reset inode.")
            }
        }
        if (anyTrashed && !fs.lstat(paths.trashManifest(trashId)).isFile) {
            return pauseReport(pkg, "Verification failed: Trash manifest missing after RESET.")
        }

        // 5. Commit metadata, then re-enable & clear journal.
        val metaRc = metadataStore.write(
            meta.copy(
                slots = meta.slots.map {
                    if (it.id == slotId) it.copy(
                        cachedSizeBytes = 0L,
                        ceInode = if (isActive) fs.lstat(paths.liveCe(pkg)).toInode() else null,
                        deInode = if (isActive) fs.lstat(paths.liveDe(pkg)).toInode() else null,
                        extInode = null
                    ) else it
                }
            )
        )
        if (metaRc != FileSystem.ERR_OK) {
            return pauseReport(pkg, "Could not update metadata (${fs.errnoName(metaRc)}) during RESET recovery.")
        }
        return clearAndReport(entry, "Recovered interrupted account reset for $pkg")
    }

    private fun recoverDeleteSlot(entry: JournalEntry): RecoveryReport {
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
            ?: return pauseReport(entry.packageName, "Invalid package name in DELETE_SLOT journal.")
        val slotId = entry.fromSlotId.takeIf { Validators.isValidSlotId(it) }
            ?: return pauseReport(pkg, "Invalid slot ID in DELETE_SLOT journal.")
        val trashId = runCatching { Validators.validateTrashId(entry.trashId) }.getOrNull()
            ?: return pauseReport(pkg, "Missing or invalid trashId in DELETE_SLOT journal.")

        val meta = metadataStore.readOrRebuild(pkg)
            ?: return pauseReport(pkg, "Vault metadata missing for $pkg during DELETE_SLOT recovery.")
        if (meta.activeSlotId == slotId) {
            return pauseReport(pkg, "Refusing to complete DELETE_SLOT for currently active account '$slotId'.")
        }

        if (entry.switchMode == SwitchEngineMode.BIND_MOUNT) {
            if (slotId == "main") {
                return pauseReport(pkg, "Refusing to delete Main slot in BIND_MOUNT mode.")
            }
            val slotRoot = paths.bindSlotRoot(pkg, slotId)
            val trashSlot = "${paths.bindTrashDir(trashId)}/slot"
            val slotSt = fs.lstat(slotRoot)
            val trashSt = fs.lstat(trashSlot)
            if (slotSt.isSymlink || trashSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in bind-vault slot during DELETE_SLOT recovery.")
            }
            if ((slotSt.exists && !slotSt.isDir) || (trashSt.exists && !trashSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in bind-vault slot during DELETE_SLOT recovery.")
            }
            val origIno = entry.liveCeInodeBefore
            if (origIno != null) {
                val atSlot = slotSt.isDir && slotSt.toInode() == origIno
                val atTrash = trashSt.isDir && trashSt.toInode() == origIno
                when {
                    atSlot && !trashSt.exists -> {
                        val rc = trashManager.moveDirToTrash(slotRoot, "bind_slot", trashId, "slot")
                        if (rc != FileSystem.ERR_OK) {
                            return pauseReport(pkg, "Could not move bind slot to Trash (${fs.errnoName(rc)}).")
                        }
                    }
                    atTrash && !slotSt.exists -> Unit
                    else -> return pauseReport(pkg, "Unexpected bind slot layout during DELETE_SLOT recovery (expected inode $origIno).")
                }
            } else if (slotSt.exists || trashSt.exists) {
                return pauseReport(pkg, "Unexpected bind slot folder during DELETE_SLOT recovery.")
            }

            val trashSlotAfter = fs.lstat(trashSlot)
            if (!fs.lstat(paths.bindTrashManifest(trashId)).isFile) {
                val slotName = meta.slots.firstOrNull { it.id == slotId }?.name ?: slotId
                val now = System.currentTimeMillis()
                val mRc = trashManager.writeTrashManifest(
                    TrashItem(
                        trashId = trashId,
                        origin = TrashOrigin.DELETED_ACCOUNT,
                        packageName = pkg,
                        slotId = slotId,
                        displayName = slotName,
                        hasCe = fs.lstat("$trashSlot/ce").isDir,
                        hasDe = fs.lstat("$trashSlot/de").isDir,
                        hasExt = fs.lstat("$trashSlot/ext").isDir,
                        sizeBytes = TreeOps.computeDirSize(fs, paths.bindTrashDir(trashId)),
                        createdAtMs = now,
                        expiresAtMs = now + TrashManager.RETENTION_MS,
                        isBindVault = true
                    )
                )
                if (mRc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not write bind Trash manifest (${fs.errnoName(mRc)}) during DELETE_SLOT recovery.")
                }
            }
            if (fs.lstat(slotRoot).exists) {
                return pauseReport(pkg, "Verification failed: bind slot folder still exists.")
            }
            if (origIno != null && (!trashSlotAfter.isDir || trashSlotAfter.toInode() != origIno)) {
                return pauseReport(pkg, "Verification failed: deleted bind slot not verified in Trash.")
            }
            if (!fs.lstat(paths.bindTrashManifest(trashId)).isFile) {
                return pauseReport(pkg, "Verification failed: bind Trash manifest missing after DELETE_SLOT.")
            }
            if (meta.slots.any { it.id == slotId }) {
                val metaRc = metadataStore.write(meta.copy(slots = meta.slots.filterNot { it.id == slotId }))
                if (metaRc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not update metadata (${fs.errnoName(metaRc)}) during DELETE_SLOT recovery.")
                }
            }
            return clearAndReport(entry, "Recovered interrupted delete for $pkg")
        }

        data class DeleteScope(
            val scope: String,
            val slotPath: String,
            val trashDataPath: String,
            val origIno: FileInode?
        )

        val scopes = listOf(
            DeleteScope("ce", paths.slotCe(pkg, slotId), "${paths.trashDirCe(trashId)}/data", entry.liveCeInodeBefore),
            DeleteScope("de", paths.slotDe(pkg, slotId), "${paths.trashDirDe(trashId)}/data", entry.liveDeInodeBefore),
            DeleteScope("ext", paths.slotExt(pkg, slotId), "${paths.trashDirExt(trashId)}/data", entry.liveExtInodeBefore)
        )

        for (s in scopes) {
            val slotSt = fs.lstat(s.slotPath)
            val trashSt = fs.lstat(s.trashDataPath)
            if (slotSt.isSymlink || trashSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in ${s.scope.uppercase()} during DELETE_SLOT recovery.")
            }
            if ((slotSt.exists && !slotSt.isDir) || (trashSt.exists && !trashSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in ${s.scope.uppercase()} during DELETE_SLOT recovery.")
            }
            val origIno = s.origIno
            if (origIno != null) {
                val atSlot = slotSt.isDir && slotSt.toInode() == origIno
                val atTrash = trashSt.isDir && trashSt.toInode() == origIno
                when {
                    atSlot && !trashSt.exists -> {
                        val rc = trashManager.moveDirToTrash(s.slotPath, s.scope, trashId, "data")
                        if (rc != FileSystem.ERR_OK) {
                            return pauseReport(pkg, "Could not move ${s.scope.uppercase()} to Trash (${fs.errnoName(rc)}).")
                        }
                    }
                    atTrash && !slotSt.exists -> Unit
                    else -> return pauseReport(
                        pkg,
                        "Unexpected ${s.scope.uppercase()} folder layout during DELETE_SLOT recovery (expected inode $origIno)."
                    )
                }
            } else {
                if (slotSt.exists || trashSt.exists) {
                    return pauseReport(pkg, "Unexpected ${s.scope.uppercase()} folder during DELETE_SLOT recovery.")
                }
            }
        }

        // Ensure Trash manifest exists.
        val hasCe = fs.lstat("${paths.trashDirCe(trashId)}/data").isDir
        val hasDe = fs.lstat("${paths.trashDirDe(trashId)}/data").isDir
        val hasExt = fs.lstat("${paths.trashDirExt(trashId)}/data").isDir
        if (!fs.lstat(paths.trashManifest(trashId)).isFile) {
            val slotName = meta.slots.firstOrNull { it.id == slotId }?.name ?: slotId
            val now = System.currentTimeMillis()
            val mRc = trashManager.writeTrashManifest(
                TrashItem(
                    trashId = trashId,
                    origin = TrashOrigin.DELETED_ACCOUNT,
                    packageName = pkg,
                    slotId = slotId,
                    displayName = slotName,
                    hasCe = hasCe,
                    hasDe = hasDe,
                    hasExt = hasExt,
                    sizeBytes = TreeOps.computeDirSize(fs, paths.trashDirCe(trashId)) +
                        TreeOps.computeDirSize(fs, paths.trashDirDe(trashId)) +
                        TreeOps.computeDirSize(fs, paths.trashDirExt(trashId)),
                    createdAtMs = now,
                    expiresAtMs = now + TrashManager.RETENTION_MS
                )
            )
            if (mRc != FileSystem.ERR_OK) {
                return pauseReport(pkg, "Could not write Trash manifest (${fs.errnoName(mRc)}) during DELETE_SLOT recovery.")
            }
        }

        // Strict verification of final layout before updating metadata or clearing journal.
        for (s in scopes) {
            val slotSt = fs.lstat(s.slotPath)
            val trashSt = fs.lstat(s.trashDataPath)
            if (slotSt.exists) {
                return pauseReport(pkg, "Verification failed: parked ${s.scope.uppercase()} folder still exists.")
            }
            if (s.origIno != null && (!trashSt.isDir || trashSt.toInode() != s.origIno)) {
                return pauseReport(pkg, "Verification failed: deleted ${s.scope.uppercase()} folder not verified in Trash.")
            }
        }
        if (!fs.lstat(paths.trashManifest(trashId)).isFile) {
            return pauseReport(pkg, "Verification failed: Trash manifest missing after DELETE_SLOT.")
        }

        if (meta.slots.any { it.id == slotId }) {
            val metaRc = metadataStore.write(meta.copy(slots = meta.slots.filterNot { it.id == slotId }))
            if (metaRc != FileSystem.ERR_OK) {
                return pauseReport(pkg, "Could not update metadata (${fs.errnoName(metaRc)}) during DELETE_SLOT recovery.")
            }
        }
        return clearAndReport(entry, "Recovered interrupted delete for $pkg")
    }

    private fun recoverRemoveApp(entry: JournalEntry): RecoveryReport {
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
            ?: return pauseReport(entry.packageName, "Invalid package name in REMOVE_APP journal.")
        val keepSlotId = entry.fromSlotId.takeIf { Validators.isValidSlotId(it) }
            ?: return pauseReport(pkg, "Invalid kept slot ID in REMOVE_APP journal.")
        val appTrashId = runCatching { Validators.validateTrashId(entry.trashId) }.getOrNull()
            ?: return pauseReport(pkg, "Missing or invalid app vault trashId in REMOVE_APP journal.")

        // Verify the kept live app folder was never disturbed.
        val liveCeSt = fs.lstat(paths.liveCe(pkg))
        if (liveCeSt.isSymlink) {
            return pauseReport(pkg, "Symlink detected at live CE path during REMOVE_APP recovery.")
        }
        if (entry.liveCeInodeBefore != null && liveCeSt.toInode() != entry.liveCeInodeBefore) {
            return pauseReport(pkg, "Live CE inode mismatch during REMOVE_APP recovery (expected ${entry.liveCeInodeBefore}).")
        }

        if (entry.switchMode == SwitchEngineMode.BIND_MOUNT) {
            fs.forceStopPackage(pkg)
            fs.unmountNamespaces(paths.liveExt(pkg), includeDataAlias = false, includeExtTargets = true)
            fs.unmountNamespaces(paths.liveDe(pkg), includeDataAlias = false, includeExtTargets = false)
            fs.unmountNamespaces(paths.liveCe(pkg), includeDataAlias = true, includeExtTargets = false)

            val bindAppDir = paths.bindAppDir(pkg)
            val trashBindApp = "${paths.bindTrashDir(appTrashId)}/bind_app"
            val appDirSt = fs.lstat(bindAppDir)
            val trashAppSt = fs.lstat(trashBindApp)
            if (appDirSt.isSymlink || trashAppSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in bind app vault during REMOVE_APP recovery.")
            }
            if ((appDirSt.exists && !appDirSt.isDir) || (trashAppSt.exists && !trashAppSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in bind app vault during REMOVE_APP recovery.")
            }
            val expectedBindIno = entry.targetCeInodeBefore
            if (expectedBindIno != null) {
                val atVault = appDirSt.isDir && appDirSt.toInode() == expectedBindIno
                val atTrash = trashAppSt.isDir && trashAppSt.toInode() == expectedBindIno
                if (!((atVault && !trashAppSt.exists) || (atTrash && !appDirSt.exists))) {
                    return pauseReport(pkg, "Unexpected bind app vault layout during REMOVE_APP recovery (expected inode $expectedBindIno).")
                }
            } else if (appDirSt.exists || trashAppSt.exists) {
                return pauseReport(pkg, "Unexpected bind app vault folder during REMOVE_APP recovery.")
            }

            val metaFromVault = metadataStore.read(pkg)
            val metaFromTrash = run {
                val raw = fs.readFileNoFollow("$trashBindApp/meta.json", maxBytes = 256 * 1024) ?: return@run null
                val obj = SimpleJson.parseObject(raw.decodeToString()) ?: return@run null
                obj.optObjectList("slots").associate { m ->
                    m.optString("id") to Validators.sanitizeDisplayName(m.optString("name"), m.optString("id"))
                }
            }
            val slotNames = buildMap {
                metaFromTrash?.let { putAll(it) }
                metaFromVault?.slots?.forEach { put(it.id, it.name) }
            }
            val remainingSlotIds = linkedSetOf<String>()
            slotNames.keys.filter { Validators.isValidSlotId(it) && it != "main" && it != keepSlotId }.forEach { remainingSlotIds += it }
            if (fs.lstat(paths.bindSlotsDir(pkg)).isDir) {
                fs.listDir(paths.bindSlotsDir(pkg))
                    ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidSlotId(it.name) && it.name != "main" && it.name != keepSlotId }
                    ?.forEach { remainingSlotIds += it.name }
            }

            val now = System.currentTimeMillis()
            for (slotId in remainingSlotIds) {
                val slotTrashId = trashManager.deterministicTrashId(appTrashId, slotId)
                val slotRoot = paths.bindSlotRoot(pkg, slotId)
                val trashSlot = "${paths.bindTrashDir(slotTrashId)}/slot"
                if (fs.lstat(slotRoot).isSymlink) {
                    return pauseReport(pkg, "Symlink detected in bind slot '$slotId' during REMOVE_APP recovery.")
                }
                if (fs.lstat(slotRoot).isDir) {
                    val rc = trashManager.moveDirToTrash(slotRoot, "bind_slot", slotTrashId, "slot")
                    if (rc != FileSystem.ERR_OK) {
                        return pauseReport(pkg, "Could not move bind slot '$slotId' to Trash (${fs.errnoName(rc)}).")
                    }
                }
                if (fs.lstat(trashSlot).isDir) {
                    val hasCe = fs.lstat("$trashSlot/ce").isDir
                    val hasDe = fs.lstat("$trashSlot/de").isDir
                    val hasExt = fs.lstat("$trashSlot/ext").isDir
                    val existing = trashManager.readManifest(slotTrashId)
                    if (existing == null || existing.hasCe != hasCe || existing.hasDe != hasDe || existing.hasExt != hasExt) {
                        val mRc = trashManager.writeTrashManifest(
                            TrashItem(
                                trashId = slotTrashId,
                                origin = TrashOrigin.REMOVED_APP,
                                packageName = pkg,
                                slotId = slotId,
                                displayName = slotNames[slotId] ?: slotId,
                                hasCe = hasCe,
                                hasDe = hasDe,
                                hasExt = hasExt,
                                sizeBytes = TreeOps.computeDirSize(fs, paths.bindTrashDir(slotTrashId)),
                                createdAtMs = now,
                                expiresAtMs = now + TrashManager.RETENTION_MS,
                                isBindVault = true
                            )
                        )
                        if (mRc != FileSystem.ERR_OK) {
                            return pauseReport(pkg, "Could not write bind Trash manifest for slot '$slotId' (${fs.errnoName(mRc)}).")
                        }
                    }
                }
            }

            if (fs.lstat(bindAppDir).isDir) {
                val rc = trashManager.moveDirToTrash(bindAppDir, "bind_app", appTrashId, "bind_app")
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not move bind app vault to Trash (${fs.errnoName(rc)}).")
                }
            }

            if (entry.liveCeInodeBefore != null && fs.lstat(paths.liveCe(pkg)).toInode() != entry.liveCeInodeBefore) {
                return pauseReport(pkg, "Verification failed: live CE directory changed during REMOVE_APP recovery.")
            }
            if (fs.lstat(bindAppDir).exists) {
                return pauseReport(pkg, "Verification failed: bind app vault folder still exists.")
            }
            if (expectedBindIno != null) {
                val trashSt = fs.lstat(trashBindApp)
                if (!trashSt.isDir || trashSt.toInode() != expectedBindIno) {
                    return pauseReport(pkg, "Verification failed: bind app vault not verified in Trash.")
                }
            }
            for (slotId in remainingSlotIds) {
                val slotTrashId = trashManager.deterministicTrashId(appTrashId, slotId)
                if (fs.lstat("${paths.bindTrashDir(slotTrashId)}/slot").isDir && !fs.lstat(paths.bindTrashManifest(slotTrashId)).isFile) {
                    return pauseReport(pkg, "Verification failed: bind Trash manifest missing for removed slot '$slotId'.")
                }
            }
            return clearAndReport(entry, "Recovered interrupted app removal for $pkg")
        }

        data class AppDirScope(
            val scope: String,
            val appDir: String,
            val slotsDir: String,
            val trashAppVault: String,
            val expectedIno: FileInode?
        )

        val appScopes = listOf(
            AppDirScope("ce", paths.appDirCe(pkg), paths.slotsDirCe(pkg), "${paths.trashDirCe(appTrashId)}/app_vault", entry.targetCeInodeBefore),
            AppDirScope("de", paths.appDirDe(pkg), paths.slotsDirDe(pkg), "${paths.trashDirDe(appTrashId)}/app_vault", entry.targetDeInodeBefore),
            AppDirScope("ext", paths.appDirExt(pkg), paths.slotsDirExt(pkg), "${paths.trashDirExt(appTrashId)}/app_vault", entry.targetExtInodeBefore)
        )

        // Reject symlinks/non-dirs and unexpected inodes before moving anything.
        for (s in appScopes) {
            val dirSt = fs.lstat(s.appDir)
            val trashSt = fs.lstat(s.trashAppVault)
            if (dirSt.isSymlink || trashSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in ${s.scope.uppercase()} app vault during REMOVE_APP recovery.")
            }
            if ((dirSt.exists && !dirSt.isDir) || (trashSt.exists && !trashSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in ${s.scope.uppercase()} app vault during REMOVE_APP recovery.")
            }
            if (s.expectedIno != null) {
                val atVault = dirSt.isDir && dirSt.toInode() == s.expectedIno
                val atTrash = trashSt.isDir && trashSt.toInode() == s.expectedIno
                if (!((atVault && !trashSt.exists) || (atTrash && !dirSt.exists))) {
                    return pauseReport(
                        pkg,
                        "Unexpected ${s.scope.uppercase()} app vault layout during REMOVE_APP recovery (expected inode ${s.expectedIno})."
                    )
                }
            } else if (dirSt.exists || trashSt.exists) {
                return pauseReport(pkg, "Unexpected ${s.scope.uppercase()} app vault folder during REMOVE_APP recovery.")
            }
        }

        // Discover parked slot metadata from vault meta.json (if still in vault) or from trashed app_vault/meta.json.
        val metaFromVault = metadataStore.read(pkg)
        val metaFromTrashedAppVault = run {
            val raw = fs.readFileNoFollow("${paths.trashDirCe(appTrashId)}/app_vault/meta.json", maxBytes = 256 * 1024)
                ?: return@run null
            val obj = SimpleJson.parseObject(raw.decodeToString()) ?: return@run null
            obj.optObjectList("slots").associate { m ->
                m.optString("id") to Validators.sanitizeDisplayName(m.optString("name"), m.optString("id"))
            }
        }
        val slotNames = buildMap {
            metaFromTrashedAppVault?.let { putAll(it) }
            metaFromVault?.slots?.forEach { put(it.id, it.name) }
        }

        val remainingSlotIds = linkedSetOf<String>()
        slotNames.keys.filter { Validators.isValidSlotId(it) && it != keepSlotId }.forEach { remainingSlotIds += it }
        for (s in appScopes) {
            if (fs.lstat(s.slotsDir).isDir) {
                fs.listDir(s.slotsDir)
                    ?.filter { it.kind == FileSystem.EntryKind.DIR && Validators.isValidSlotId(it.name) && it.name != keepSlotId }
                    ?.forEach { remainingSlotIds += it.name }
            }
        }

        // Move any remaining parked slots to their deterministic Trash IDs and ensure manifests exist.
        val now = System.currentTimeMillis()
        for (slotId in remainingSlotIds) {
            val slotTrashId = trashManager.deterministicTrashId(appTrashId, slotId)
            val ceSlot = paths.slotCe(pkg, slotId)
            val deSlot = paths.slotDe(pkg, slotId)
            val extSlot = paths.slotExt(pkg, slotId)
            if (fs.lstat(ceSlot).isSymlink || fs.lstat(deSlot).isSymlink || fs.lstat(extSlot).isSymlink) {
                return pauseReport(pkg, "Symlink detected in parked slot '$slotId' during REMOVE_APP recovery.")
            }
            if (fs.lstat(ceSlot).isDir) {
                val rc = trashManager.moveDirToTrash(ceSlot, "ce", slotTrashId, "data")
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not move slot '$slotId' CE to Trash (${fs.errnoName(rc)}).")
                }
            }
            if (fs.lstat(deSlot).isDir) {
                val rc = trashManager.moveDirToTrash(deSlot, "de", slotTrashId, "data")
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not move slot '$slotId' DE to Trash (${fs.errnoName(rc)}).")
                }
            }
            if (fs.lstat(extSlot).isDir) {
                val rc = trashManager.moveDirToTrash(extSlot, "ext", slotTrashId, "data")
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not move slot '$slotId' EXT to Trash (${fs.errnoName(rc)}).")
                }
            }
            val hasCe = fs.lstat("${paths.trashDirCe(slotTrashId)}/data").isDir
            val hasDe = fs.lstat("${paths.trashDirDe(slotTrashId)}/data").isDir
            val hasExt = fs.lstat("${paths.trashDirExt(slotTrashId)}/data").isDir
            if (hasCe || hasDe || hasExt) {
                val existing = trashManager.readManifest(slotTrashId)
                if (existing == null || existing.hasCe != hasCe || existing.hasDe != hasDe || existing.hasExt != hasExt) {
                    val mRc = trashManager.writeTrashManifest(
                        TrashItem(
                            trashId = slotTrashId,
                            origin = TrashOrigin.REMOVED_APP,
                            packageName = pkg,
                            slotId = slotId,
                            displayName = slotNames[slotId] ?: slotId,
                            hasCe = hasCe,
                            hasDe = hasDe,
                            hasExt = hasExt,
                            sizeBytes = TreeOps.computeDirSize(fs, paths.trashDirCe(slotTrashId)) +
                                TreeOps.computeDirSize(fs, paths.trashDirDe(slotTrashId)) +
                                TreeOps.computeDirSize(fs, paths.trashDirExt(slotTrashId)),
                            createdAtMs = now,
                            expiresAtMs = now + TrashManager.RETENTION_MS
                        )
                    )
                    if (mRc != FileSystem.ERR_OK) {
                        return pauseReport(pkg, "Could not write Trash manifest for slot '$slotId' (${fs.errnoName(mRc)}).")
                    }
                }
            }
        }

        // Move any remaining app vault folders into appTrashId/app_vault.
        for (s in appScopes) {
            if (fs.lstat(s.appDir).isDir) {
                val rc = trashManager.moveDirToTrash(s.appDir, s.scope, appTrashId, "app_vault")
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not move ${s.scope.uppercase()} app vault to Trash (${fs.errnoName(rc)}).")
                }
            }
        }

        // Strictly verify final layout before clearing journal.
        if (entry.liveCeInodeBefore != null && fs.lstat(paths.liveCe(pkg)).toInode() != entry.liveCeInodeBefore) {
            return pauseReport(pkg, "Verification failed: live CE directory changed during REMOVE_APP recovery.")
        }
        for (s in appScopes) {
            if (fs.lstat(s.appDir).exists) {
                return pauseReport(pkg, "Verification failed: ${s.scope.uppercase()} app vault folder still exists.")
            }
            if (s.expectedIno != null) {
                val trashSt = fs.lstat(s.trashAppVault)
                if (!trashSt.isDir || trashSt.toInode() != s.expectedIno) {
                    return pauseReport(pkg, "Verification failed: ${s.scope.uppercase()} app vault not verified in Trash.")
                }
            }
        }
        for (slotId in remainingSlotIds) {
            val slotTrashId = trashManager.deterministicTrashId(appTrashId, slotId)
            val hasAny = fs.lstat("${paths.trashDirCe(slotTrashId)}/data").isDir ||
                fs.lstat("${paths.trashDirDe(slotTrashId)}/data").isDir ||
                fs.lstat("${paths.trashDirExt(slotTrashId)}/data").isDir
            if (hasAny && !fs.lstat(paths.trashManifest(slotTrashId)).isFile) {
                return pauseReport(pkg, "Verification failed: Trash manifest missing for removed slot '$slotId'.")
            }
        }

        return clearAndReport(entry, "Recovered interrupted app removal for $pkg")
    }

    private fun recoverStagedCopy(entry: JournalEntry): RecoveryReport {
        val opLabel = entry.operation.name
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
            ?: return pauseReport(entry.packageName, "Invalid package name in $opLabel journal.")
        val slotId = entry.toSlotId.takeIf { Validators.isValidSlotId(it) }
            ?: return pauseReport(pkg, "Invalid target slot ID in $opLabel journal.")

        val isBind = entry.switchMode == SwitchEngineMode.BIND_MOUNT
        val partRoot = if (isBind) paths.bindSlotPartRoot(pkg, slotId) else null
        val finalRoot = if (isBind) paths.bindSlotRoot(pkg, slotId) else null
        val cePart = if (isBind) paths.bindSlotCePart(pkg, slotId) else paths.slotCePart(pkg, slotId)
        val dePart = if (isBind) paths.bindSlotDePart(pkg, slotId) else paths.slotDePart(pkg, slotId)
        val extPart = if (isBind) paths.bindSlotExtPart(pkg, slotId) else paths.slotExtPart(pkg, slotId)
        val ceFinal = if (isBind) paths.bindSlotCe(pkg, slotId) else paths.slotCe(pkg, slotId)
        val deFinal = if (isBind) paths.bindSlotDe(pkg, slotId) else paths.slotDe(pkg, slotId)
        val extFinal = if (isBind) paths.bindSlotExt(pkg, slotId) else paths.slotExt(pkg, slotId)

        val allPaths = buildList {
            if (partRoot != null) add(partRoot)
            if (finalRoot != null) add(finalRoot)
            add(cePart); add(dePart); add(extPart)
            add(ceFinal); add(deFinal); add(extFinal)
        }
        for (p in allPaths) {
            val st = fs.lstat(p)
            if (st.isSymlink) {
                return pauseReport(pkg, "Symlink detected at $p during $opLabel recovery.")
            }
            if (st.exists && !st.isDir) {
                return pauseReport(pkg, "Non-directory detected at $p during $opLabel recovery.")
            }
        }

        val meta = metadataStore.read(pkg)
        val committedSlot = meta?.slots?.firstOrNull { it.id == slotId }

        if (committedSlot != null) {
            // Operation already wrote metadata: verify committed final layout strictly before clearing journal.
            if (meta.activeSlotId == slotId) {
                return pauseReport(pkg, "Unexpected active target slot '$slotId' during $opLabel recovery.")
            }
            if ((partRoot != null && fs.lstat(partRoot).exists) ||
                fs.lstat(cePart).exists ||
                fs.lstat(dePart).exists ||
                fs.lstat(extPart).exists
            ) {
                return pauseReport(pkg, "Leftover .part folder found alongside committed slot '$slotId'.")
            }
            val ceOk = committedSlot.ceInode == null || fs.lstat(ceFinal).let { it.isDir && it.toInode() == committedSlot.ceInode }
            val deOk = committedSlot.deInode == null || fs.lstat(deFinal).let { it.isDir && it.toInode() == committedSlot.deInode }
            val extOk = committedSlot.extInode == null || fs.lstat(extFinal).let { it.isDir && it.toInode() == committedSlot.extInode }
            if (!ceOk || !deOk || !extOk) {
                return pauseReport(pkg, "Committed slot '$slotId' directories do not match metadata inodes.")
            }
            return clearAndReport(entry, "Verified completed ${opLabel.lowercase()} for $pkg")
        }

        // Not committed in metadata: remove any `.part` staging dirs and quarantine any partially renamed final dirs.
        for (part in listOf(cePart, dePart, extPart)) {
            if (fs.lstat(part).exists) {
                val rc = TreeOps.purgeTrashOrPart(fs, part, paths)
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not clean up staging folder $part (${fs.errnoName(rc)}).")
                }
            }
        }
        if (partRoot != null && fs.lstat(partRoot).exists) {
            val rc = TreeOps.purgeTrashOrPart(fs, partRoot, paths)
            if (rc != FileSystem.ERR_OK) {
                return pauseReport(pkg, "Could not clean up staging root $partRoot (${fs.errnoName(rc)}).")
            }
        }
        if (isBind && finalRoot != null) {
            if (fs.lstat(finalRoot).exists) {
                val quarantineTrashId = trashManager.newTrashId()
                val rc = trashManager.moveDirToTrash(finalRoot, "bind_slot", quarantineTrashId, "incomplete_staged")
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not move incomplete bind slot to Trash (${fs.errnoName(rc)}).")
                }
            }
        } else {
            val partialFinals = listOf("ce" to ceFinal, "de" to deFinal, "ext" to extFinal)
                .filter { (_, p) -> fs.lstat(p).exists }
            if (partialFinals.isNotEmpty()) {
                val quarantineTrashId = trashManager.newTrashId()
                for ((scope, path) in partialFinals) {
                    val rc = trashManager.moveDirToTrash(path, scope, quarantineTrashId, "incomplete_staged")
                    if (rc != FileSystem.ERR_OK) {
                        return pauseReport(pkg, "Could not move incomplete $scope folder to Trash (${fs.errnoName(rc)}).")
                    }
                }
            }
        }

        // Strictly verify no staging or unreferenced final directories remain before clearing journal.
        for (p in allPaths) {
            if (fs.lstat(p).exists) {
                return pauseReport(pkg, "Verification failed: leftover folder $p still exists after $opLabel cleanup.")
            }
        }
        return clearAndReport(entry, "Cleaned up incomplete staging folder for $pkg")
    }

    private fun recoverMigration(entry: JournalEntry): RecoveryReport {
        val pkg = entry.packageName.takeIf { Validators.isValidPackageName(it) }
            ?: return pauseReport(entry.packageName, "Invalid package name in MIGRATE journal.")
        val slotId = entry.toSlotId.takeIf { Validators.isValidSlotId(it) }
            ?: return pauseReport(pkg, "Invalid target slot ID in MIGRATE journal.")

        val legacySlotDir = paths.legacySlotDir(pkg, slotId)
        val scopes = listOf(
            Triple("ce", paths.slotCePart(pkg, slotId), paths.slotCe(pkg, slotId)),
            Triple("de", paths.slotDePart(pkg, slotId), paths.slotDe(pkg, slotId)),
            Triple("ext", paths.slotExtPart(pkg, slotId), paths.slotExt(pkg, slotId))
        )

        // 1. Validate no symlinks, non-dirs, or simultaneous .part + final conflicts.
        for ((scope, partPath, finalPath) in scopes) {
            val partSt = fs.lstat(partPath)
            val finalSt = fs.lstat(finalPath)
            if (partSt.isSymlink || finalSt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in ${scope.uppercase()} during MIGRATE recovery.")
            }
            if ((partSt.exists && !partSt.isDir) || (finalSt.exists && !finalSt.isDir)) {
                return pauseReport(pkg, "Non-directory detected in ${scope.uppercase()} during MIGRATE recovery.")
            }
            if (partSt.exists && finalSt.exists) {
                return pauseReport(pkg, "Both .part and final folders exist for ${scope.uppercase()} during MIGRATE recovery.")
            }
        }

        // 2. Purge any remaining `.part` staging dirs.
        for ((scope, partPath, _) in scopes) {
            if (fs.lstat(partPath).exists) {
                val rc = TreeOps.purgeTrashOrPart(fs, partPath, paths)
                if (rc != FileSystem.ERR_OK) {
                    return pauseReport(pkg, "Could not clean up ${scope.uppercase()} migration staging folder (${fs.errnoName(rc)}).")
                }
            }
        }

        // 3. Strictly verify final layout: no `.part` dirs remain, and for every scope either
        // the verified final folder is present OR the legacy source is still intact so migration can resume.
        for ((scope, partPath, finalPath) in scopes) {
            if (fs.lstat(partPath).exists) {
                return pauseReport(pkg, "Verification failed: ${scope.uppercase()} .part folder still exists after MIGRATE cleanup.")
            }
            val finalSt = fs.lstat(finalPath)
            val legacySt = fs.lstat("$legacySlotDir/$scope")
            if (legacySt.isSymlink) {
                return pauseReport(pkg, "Symlink detected in legacy ${scope.uppercase()} folder during MIGRATE recovery.")
            }
            if (finalSt.exists && !finalSt.isDir) {
                return pauseReport(pkg, "Verification failed: ${scope.uppercase()} final path is not a directory.")
            }
        }
        val anyFinal = scopes.any { (_, _, finalPath) -> fs.lstat(finalPath).isDir }
        val legacyIntact = fs.lstat(legacySlotDir).isDir
        if (!anyFinal && !legacyIntact) {
            return pauseReport(pkg, "Verification failed: neither migrated slot nor legacy source exists for $pkg/$slotId.")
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

    private fun ensureEmptyDirIfMissing(path: String, uid: Int, ctx: String): Boolean {
        val st = fs.lstat(path)
        if (st.exists) return st.isDir
        val rc = fs.mkdirSingle(path, 0b111_000_000)
        if (rc != FileSystem.ERR_OK) return false
        if (uid > 10000) {
            fs.lchownNoFollow(path, uid, uid)
        }
        if (ctx.isNotBlank()) fs.lsetSelinuxContext(path, ctx)
        fs.fsyncDir(path.substringBeforeLast('/'))
        return fs.lstat(path).isDir
    }

    private fun resolveUid(pkg: String, fallback: Int): Int {
        val fresh = fs.getPackageUid(pkg)
        return if (fresh > 10000) fresh else fallback
    }

    private fun clearAndReport(entry: JournalEntry, message: String): RecoveryReport {
        // Re-enable target app strictly AFTER layout verification and BEFORE clearing journal
        // so a crash immediately after unlinkFile(journal.json) never leaves the app disabled.
        if (entry.wasEnabledBefore &&
            entry.packageName.isNotBlank() &&
            Validators.isValidPackageName(entry.packageName) &&
            !fs.isPackageEnabled(entry.packageName)
        ) {
            fs.enablePackage(entry.packageName)
        }
        val clrRc = journalStore.clear()
        if (clrRc != FileSystem.ERR_OK) {
            return RecoveryReport(
                didRecover = false,
                summary = "Could not clear recovery journal for ${entry.packageName}",
                warning = "Journal clear failed (${fs.errnoName(clrRc)}). Journal preserved.",
                recoveryNeeded = true
            )
        }
        return RecoveryReport(didRecover = true, summary = message)
    }

    private fun buildDiagnosticReport(
        summary: String,
        warning: String?,
        inspection: JournalStore.JournalReadResult
    ): String = buildString {
        appendLine("TwinSpace Recovery Diagnostic Report")
        appendLine("Summary: $summary")
        if (!warning.isNullOrBlank()) {
            appendLine("Warning: $warning")
        }
        val jPath = paths.journalFile()
        val jStat = fs.lstat(jPath)
        appendLine("Journal path: $jPath")
        appendLine(
            "Journal stat: errno=${fs.errnoName(jStat.errno)} exists=${jStat.exists} " +
                "file=${jStat.isFile} dir=${jStat.isDir} symlink=${jStat.isSymlink} " +
                "size=${jStat.size} dev=${jStat.dev} ino=${jStat.ino}"
        )
        when (inspection) {
            JournalStore.JournalReadResult.Absent -> appendLine("Journal state: ABSENT")
            is JournalStore.JournalReadResult.UnreadableOrCorrupt -> {
                appendLine("Journal state: UNREADABLE_OR_CORRUPT (${inspection.reason})")
                if (inspection.rawSnippet.isNotBlank()) {
                    appendLine("Journal snippet: ${inspection.rawSnippet}")
                }
            }
            is JournalStore.JournalReadResult.Valid -> {
                val e = inspection.entry
                appendLine(
                    "Journal entry: opId=${e.opId} op=${e.operation} mode=${e.switchMode} phase=${e.phase} " +
                        "pkg=${e.packageName} from=${e.fromSlotId} to=${e.toSlotId} " +
                        "swapExt=${e.swapExt} wasEnabled=${e.wasEnabledBefore} uid=${e.capturedUid}"
                )
                appendLine(
                    "Journal inodes: liveCe=${e.liveCeInodeBefore} liveDe=${e.liveDeInodeBefore} liveExt=${e.liveExtInodeBefore} " +
                        "targetCe=${e.targetCeInodeBefore} targetDe=${e.targetDeInodeBefore} targetExt=${e.targetExtInodeBefore}"
                )
                if (e.lastError.isNotBlank()) {
                    appendLine("Last error: ${e.lastError}")
                }
                if (Validators.isValidPackageName(e.packageName)) {
                    val pkg = e.packageName
                    val meta = metadataStore.read(pkg)
                    appendLine("Metadata activeSlotId=${meta?.activeSlotId ?: "<missing>"} enabled=${fs.isPackageEnabled(pkg)} uid=${fs.getPackageUid(pkg)}")
                    if (e.operation == JournalOperation.SWITCH &&
                        Validators.isValidSlotId(e.fromSlotId) &&
                        Validators.isValidSlotId(e.toSlotId)
                    ) {
                        fun statLine(label: String, p: String) {
                            val st = fs.lstat(p)
                            val count = if (st.isDir) fs.countDirEntries(p) else -1
                            appendLine("  $label ($p): exists=${st.exists} dir=${st.isDir} symlink=${st.isSymlink} dev=${st.dev} ino=${st.ino} uid=${st.uid} entries=$count")
                        }
                        if (e.switchMode == SwitchEngineMode.BIND_MOUNT) {
                            statLine("ce.live", paths.liveCe(pkg))
                            statLine("de.live", paths.liveDe(pkg))
                            if (e.toSlotId != "main") {
                                statLine("ce.bindTo", paths.bindSlotCe(pkg, e.toSlotId))
                                statLine("de.bindTo", paths.bindSlotDe(pkg, e.toSlotId))
                            }
                        } else {
                            statLine("ce.live", paths.liveCe(pkg))
                            statLine("ce.from", paths.slotCe(pkg, e.fromSlotId))
                            statLine("ce.fromTmp", paths.slotCeTmp(pkg, e.fromSlotId))
                            statLine("ce.to", paths.slotCe(pkg, e.toSlotId))
                            statLine("de.live", paths.liveDe(pkg))
                            statLine("de.from", paths.slotDe(pkg, e.fromSlotId))
                            statLine("de.fromTmp", paths.slotDeTmp(pkg, e.fromSlotId))
                            statLine("de.to", paths.slotDe(pkg, e.toSlotId))
                            if (e.swapExt) {
                                statLine("ext.live", paths.liveExt(pkg))
                                statLine("ext.from", paths.slotExt(pkg, e.fromSlotId))
                                statLine("ext.fromTmp", paths.slotExtTmp(pkg, e.fromSlotId))
                                statLine("ext.to", paths.slotExt(pkg, e.toSlotId))
                            }
                        }
                    }
                }
            }
        }
    }.trimEnd()
}
