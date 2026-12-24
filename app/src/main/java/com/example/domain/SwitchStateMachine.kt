package com.example.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Core TwinSpace account-switching engine with:
 * - One global [Mutex] lock covering every vault operation including recovery
 * - Runtime [ProbeGateState] enforcement (CE/DE + reboot verified required before mutation)
 * - Fsync-backed write-ahead [JournalStore]
 * - Zero `rm -rf` on account data (moves to 7-day Trash by rename)
 * - Zero silent rename→copy fallback (fails cleanly on EXDEV)
 * - `RENAME_EXCHANGE` when both sides exist & probed supported, or journaled two-rename with `RENAME_NOREPLACE`
 * - Android-recreated empty live directory quarantine by inode comparison
 * - Fresh UID read & conditional recursive relabeling (only when UID changed / fresh / mismatch)
 * - Reset via Trash (NO `pm clear`, preserving Keystore keys shared across accounts)
 * - Remove app choosing which account stays live
 */
class SwitchStateMachine(
    private val fs: FileSystem,
    private val paths: VaultPaths,
    private val globalLock: Mutex,
    private val journalStore: JournalStore,
    private val metadataStore: MetadataStore,
    private val trashManager: TrashManager,
    private val recoveryEngine: RecoveryEngine,
    private val probeGateProvider: () -> ProbeGateState,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val crashHook: (stage: String) -> Unit = {}
) {

    suspend fun recover(): EngineResult<RecoveryEngine.RecoveryReport> = globalLock.withLock {
        val report = recoveryEngine.recoverIfNeeded()
        EngineResult.Ok(report)
    }

    /**
     * Reconciles bind-mount metadata with actual Zygote mount state (never auto re-mounts).
     * Returns the list of package names whose active account was reverted from a secondary
     * account back to `"main"` (for example, after a device reboot).
     */
    suspend fun reconcileBindMounts(): EngineResult<List<String>> = globalLock.withLock {
        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard
        val revertedToMain = mutableListOf<String>()
        for (pkg in metadataStore.listManagedPackages()) {
            val meta = metadataStore.read(pkg) ?: continue
            if (meta.switchMode != SwitchEngineMode.BIND_MOUNT) continue
            val liveCe = paths.liveCe(pkg)
            val zygoteSt = fs.statInZygote(liveCe)
            if (zygoteSt.errno != FileSystem.ERR_OK) continue
            val zygoteInode = zygoteSt.toInode()
            val matchedSecondary = meta.slots.firstOrNull { slot ->
                slot.id != "main" &&
                    zygoteInode != null &&
                    fs.lstat(paths.bindSlotCe(pkg, slot.id)).toInode() == zygoteInode
            }?.id
            val actualActiveId = matchedSecondary ?: "main"
            if (meta.activeSlotId != actualActiveId) {
                val updated = meta.copy(
                    activeSlotId = actualActiveId,
                    slots = meta.slots.map { it.copy(isActive = it.id == actualActiveId) }
                )
                if (metadataStore.write(updated) == FileSystem.ERR_OK) {
                    if (meta.activeSlotId != "main" && actualActiveId == "main") {
                        revertedToMain += pkg
                    }
                }
            }
        }
        EngineResult.Ok(revertedToMain)
    }

    /**
     * Enrolls a new app into TwinSpace. Bind-mount is the ONLY mode for new apps;
     * legacy rename-mode code is kept solely to recover or safely handle existing rename-mode apps.
     */
    suspend fun enrollApp(
        packageName: String,
        includeExternalDefault: Boolean
    ): EngineResult<AppMetadata> = globalLock.withLock {
        val switchMode = SwitchEngineMode.BIND_MOUNT
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick an installed app from the list.") }

        val gate = probeGateProvider()
        gate.blockReasonFor(switchMode)?.let { reason ->
            return@withLock EngineResult.Err("Compatibility check required", reason, "Open Settings → Diagnostics to run the check.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        metadataStore.read(safePkg)?.let { existing ->
            return@withLock EngineResult.Ok(existing)
        }

        val uid = fs.getPackageUid(safePkg)
        if (uid <= 0) {
            return@withLock EngineResult.Err("App not installed", "$safePkg was not found on this device.", "Install the app and try again.")
        }

        val allowExt = includeExternalDefault && gate.canIsolateExternalFor(switchMode)
        val now = clockMs()
        val mainSlot = AccountSlot(
            id = "main",
            name = "Main",
            colorKey = AccountColor.BLUE.key,
            isActive = true,
            includeExternal = allowExt,
            lastKnownUid = uid,
            lastCeContext = fs.getSelinuxContext(paths.liveCe(safePkg)),
            lastDeContext = fs.getSelinuxContext(paths.liveDe(safePkg)),
            lastExtContext = if (allowExt) fs.getSelinuxContext(paths.liveExt(safePkg)) else "",
            ceInode = fs.lstat(paths.liveCe(safePkg)).toInode(),
            deInode = fs.lstat(paths.liveDe(safePkg)).toInode(),
            extInode = if (allowExt) fs.lstat(paths.liveExt(safePkg)).toInode() else null,
            createdAtMs = now,
            lastUsedAtMs = now
        )
        val meta = AppMetadata(
            packageName = safePkg,
            activeSlotId = mainSlot.id,
            includeExternalByDefault = allowExt,
            slots = listOf(mainSlot),
            switchMode = switchMode
        )
        val rc = metadataStore.write(meta)
        if (rc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err("Could not save app", fs.errnoName(rc), "Check root permissions and free storage.", rc)
        }
        val warning = if (includeExternalDefault && !gate.canIsolateExternalFor(switchMode)) {
            "External app files are not isolated because the external check did not pass."
        } else null
        EngineResult.Ok(meta, warning = warning)
    }

    /**
     * Safely stops the target app, unmounts any active secondary bind-mount across namespaces,
     * and verifies in the Zygote namespace that both CE and DE point back to Main.
     * Does not auto-launch the target app.
     */
    suspend fun returnToMain(
        packageName: String,
        onStage: (SwitchStage) -> Unit = {}
    ): EngineResult<AppMetadata> = switchAccount(
        packageName = packageName,
        targetSlotId = "main",
        launchAfter = false,
        onStage = onStage
    )

    suspend fun createFreshAccount(
        packageName: String,
        displayName: String,
        colorKey: String,
        includeExternal: Boolean
    ): EngineResult<AccountSlot> = globalLock.withLock {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick an installed app.") }

        val gate = probeGateProvider()
        if (!gate.canMutateAccounts) {
            val reason = gate.blockReason().orEmpty()
            return@withLock EngineResult.Err("Compatibility check required", reason, "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock EngineResult.Err("App not added", "Add $safePkg to TwinSpace first.", "Go to Add app.")
        gate.blockReasonFor(meta.switchMode)?.let { reason ->
            return@withLock EngineResult.Err("Compatibility check required", reason, "Run the compatibility check first.")
        }

        val slotId = "slot_" + UUID.randomUUID().toString().replace("-", "").lowercase().take(10)
        val cleanName = Validators.sanitizeDisplayName(displayName, "Account ${meta.slots.size + 1}")
        val allowExt = includeExternal && gate.canIsolateExternalFor(meta.switchMode)
        val now = clockMs()
        val newSlot = AccountSlot(
            id = slotId,
            name = cleanName,
            colorKey = AccountColor.fromKey(colorKey).key,
            isActive = false,
            includeExternal = allowExt,
            cachedSizeBytes = 0L,
            createdAtMs = now,
            lastUsedAtMs = now
        )
        val updated = meta.copy(slots = meta.slots + newSlot)
        val rc = metadataStore.write(updated)
        if (rc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err("Could not create account", fs.errnoName(rc), "Check root access and storage.", rc)
        }
        val warning = if (includeExternal && !gate.canIsolateExternalFor(meta.switchMode)) {
            "External files isolation is disabled because the external check did not pass."
        } else null
        EngineResult.Ok(newSlot, warning = warning)
    }

    suspend fun updateAccountAppearance(
        packageName: String,
        slotId: String,
        newName: String,
        newColorKey: String
    ): EngineResult<AccountSlot> = globalLock.withLock {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick a valid app.") }
        val safeSlot = runCatching { Validators.validateSlotId(slotId) }
            .getOrElse { return@withLock EngineResult.Err("Invalid account", it.message.orEmpty(), "Refresh the account list.") }

        val gate = probeGateProvider()
        if (!gate.canMutateAccounts) {
            val reason = gate.blockReason().orEmpty()
            return@withLock EngineResult.Err("Update blocked", reason, "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock EngineResult.Err("App not found", "$safePkg metadata is missing.", "Refresh the list.")
        gate.blockReasonFor(meta.switchMode)?.let { reason ->
            return@withLock EngineResult.Err("Update blocked", reason, "Run the compatibility check first.")
        }
        val target = meta.slots.firstOrNull { it.id == safeSlot }
            ?: return@withLock EngineResult.Err("Account not found", "The selected account no longer exists.", "Refresh the list.")

        val updatedSlot = target.copy(
            name = Validators.sanitizeDisplayName(newName, target.name),
            colorKey = AccountColor.fromKey(newColorKey).key
        )
        val rc = metadataStore.write(meta.copy(slots = meta.slots.map { if (it.id == safeSlot) updatedSlot else it }))
        if (rc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err("Save failed", fs.errnoName(rc), "Try again.", rc)
        }
        EngineResult.Ok(updatedSlot)
    }

    /**
     * Full switch state machine:
     * IDLE → PREFLIGHT → LOCKED → JOURNALED → PARKED → ACTIVATED → LABELED → VERIFIED → COMMITTED
     */
    suspend fun switchAccount(
        packageName: String,
        targetSlotId: String,
        launchAfter: Boolean,
        onStage: (SwitchStage) -> Unit = {}
    ): EngineResult<AppMetadata> = globalLock.withLock {
        val startedNs = System.nanoTime()
        onStage(SwitchStage.PREFLIGHT)

        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock fail(onStage, "Invalid app ID", it.message.orEmpty(), "Pick an installed app.") }
        val toId = runCatching { Validators.validateSlotId(targetSlotId) }
            .getOrElse { return@withLock fail(onStage, "Invalid account ID", it.message.orEmpty(), "Refresh your accounts.") }

        val gate = probeGateProvider()
        if (!gate.canMutateAccounts) {
            return@withLock fail(onStage, "Switching blocked", gate.blockReason().orEmpty(), "Open Settings → Diagnostics to pass the check.")
        }

        // Always recover and verify no journal remains before starting any switch.
        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) {
            onStage(SwitchStage.FAILED)
            return@withLock guard
        }

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock fail(onStage, "App not found", "Vault records for $safePkg are missing.", "Re-add the app from Add app.")
        gate.blockReasonFor(meta.switchMode)?.let { reason ->
            return@withLock fail(onStage, "Switching blocked", reason, "Open Settings → Diagnostics to pass the check.")
        }

        if (meta.switchMode == SwitchEngineMode.BIND_MOUNT) {
            return@withLock switchAccountBindMount(
                safePkg = safePkg,
                meta = meta,
                toId = toId,
                launchAfter = launchAfter,
                gate = gate,
                startedNs = startedNs,
                onStage = onStage
            )
        }

        val fromId = meta.activeSlotId
        val fromSlot = meta.slots.firstOrNull { it.id == fromId }
            ?: return@withLock fail(onStage, "Active account missing", "Active account record is inconsistent.", "Run Recovery in Diagnostics.")
        val toSlot = meta.slots.firstOrNull { it.id == toId }
            ?: return@withLock fail(onStage, "Account not found", "Target account no longer exists.", "Refresh your accounts.")

        if (fromId == toId) {
            onStage(SwitchStage.COMMITTED)
            if (launchAfter) fs.launchPackage(safePkg)
            return@withLock EngineResult.Ok(meta, durationMs = elapsedMs(startedNs))
        }

        val freshUid = fs.getPackageUid(safePkg)
        if (freshUid <= 10000) {
            return@withLock fail(
                onStage,
                "App not installed",
                "Could not read app UID for $safePkg.",
                "Reinstall the app before switching accounts."
            )
        }

        val liveCe = paths.liveCe(safePkg)
        val liveDe = paths.liveDe(safePkg)
        val liveExt = paths.liveExt(safePkg)
        val fromCe = paths.slotCe(safePkg, fromId)
        val fromDe = paths.slotDe(safePkg, fromId)
        val fromExt = paths.slotExt(safePkg, fromId)
        val toCe = paths.slotCe(safePkg, toId)
        val toDe = paths.slotDe(safePkg, toId)
        val toExt = paths.slotExt(safePkg, toId)

        val swapExt = gate.canIsolateExternalRename && (fromSlot.includeExternal || toSlot.includeExternal)
        val extWarning = if (!gate.canIsolateExternalRename && (fromSlot.includeExternal || toSlot.includeExternal)) {
            "Switched without external files because the external check did not pass."
        } else null

        // Preflight symlink check on EVERY path we touch.
        val checkPaths = buildList {
            add(liveCe); add(liveDe); add(fromCe); add(fromDe); add(toCe); add(toDe)
            if (swapExt) { add(liveExt); add(fromExt); add(toExt) }
        }
        for (p in checkPaths) {
            if (fs.lstat(p).isSymlink) {
                return@withLock fail(
                    onStage,
                    "Unsafe folder link",
                    "Detected a symlink at $p.",
                    "Switching stopped to protect your data."
                )
            }
        }

        // Preflight: ensure vault parent directories exist.
        fs.mkdirsNoFollow(paths.slotsDirCe(safePkg))
        fs.mkdirsNoFollow(paths.slotsDirDe(safePkg))
        if (swapExt) fs.mkdirsNoFollow(paths.slotsDirExt(safePkg))

        // Preflight: parked destination for `fromId` must NOT already hold data!
        if (fs.lstat(fromCe).exists || fs.lstat(fromDe).exists || (swapExt && fs.lstat(fromExt).exists)) {
            return@withLock fail(
                onStage,
                "Parked folder already exists",
                "Destination for ${fromSlot.name} is not empty.",
                "TwinSpace refused to overwrite it. Run Diagnostics recovery first."
            )
        }

        // Capture SELinux contexts before moving anything.
        val ceCtx = fs.getSelinuxContext(liveCe).ifBlank { fromSlot.lastCeContext }
        val deCtx = fs.getSelinuxContext(liveDe).ifBlank { fromSlot.lastDeContext }
        val extCtx = if (swapExt) fs.getSelinuxContext(liveExt).ifBlank { fromSlot.lastExtContext } else ""

        // Capture Android-recreated empty live dir detection BEFORE disabling/stopping.
        val wasEnabledBefore = fs.isPackageEnabled(safePkg)

        // Write a LOCKING journal BEFORE disabling the target package so that if the process dies
        // between pm disable-user and JOURNALED, recovery still knows to re-enable the target app.
        val initialJournal = JournalEntry(
            opId = "sw_${clockMs()}_${(1000..9999).random()}",
            operation = JournalOperation.SWITCH,
            packageName = safePkg,
            fromSlotId = fromId,
            toSlotId = toId,
            phase = "LOCKING",
            wasEnabledBefore = wasEnabledBefore,
            swapExt = swapExt,
            exchangeSupported = gate.exchangeSupportedCe && gate.exchangeSupportedDe && (!swapExt || gate.exchangeSupportedExt),
            capturedUid = freshUid,
            capturedCeCtx = ceCtx,
            capturedDeCtx = deCtx,
            capturedExtCtx = extCtx,
            startedAtMs = clockMs()
        )
        val lockJournalRc = journalStore.write(initialJournal)
        if (lockJournalRc != FileSystem.ERR_OK) {
            return@withLock fail(
                onStage,
                "Could not save recovery record",
                fs.errnoName(lockJournalRc),
                "No account data was moved."
            )
        }

        // LOCKED: disable target + force-stop + confirm all processes for UID are dead.
        onStage(SwitchStage.LOCKED)
        if (wasEnabledBefore) {
            fs.disablePackage(safePkg)
        }
        fs.forceStopPackage(safePkg)
        var attempts = 0
        while (fs.isProcessRunningForUid(freshUid) && attempts < 20) {
            Thread.sleep(50L)
            fs.forceStopPackage(safePkg)
            attempts++
        }
        if (fs.isProcessRunningForUid(freshUid)) {
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            journalStore.clear()
            return@withLock fail(
                onStage,
                "App is still running",
                "Could not stop all background processes for $safePkg.",
                "Close the app manually and try again."
            )
        }
        crashHook("SWITCH_LOCKED")

        // Quarantine empty Android-recreated live dirs if their inode does not match saved active inode.
        var qCeTrash = ""
        var qDeTrash = ""
        var qExtTrash = ""
        val liveCeStatBefore = fs.lstat(liveCe)
        val liveDeStatBefore = fs.lstat(liveDe)
        val liveExtStatBefore = if (swapExt) fs.lstat(liveExt) else FileSystem.Stat(FileSystem.ERR_ENOENT)

        val emptyCeRecreated = liveCeStatBefore.isDir &&
            fromSlot.ceInode != null &&
            liveCeStatBefore.toInode() != fromSlot.ceInode &&
            TreeOps.isDirectoryEffectivelyEmpty(fs, liveCe)
        val emptyDeRecreated = liveDeStatBefore.isDir &&
            fromSlot.deInode != null &&
            liveDeStatBefore.toInode() != fromSlot.deInode &&
            TreeOps.isDirectoryEffectivelyEmpty(fs, liveDe)

        val targetCeInode = fs.lstat(toCe).toInode()
        val targetDeInode = fs.lstat(toDe).toInode()
        val targetExtInode = if (swapExt) fs.lstat(toExt).toInode() else null

        var journal = initialJournal.copy(
            phase = "JOURNALED",
            liveCeInodeBefore = liveCeStatBefore.toInode(),
            liveDeInodeBefore = liveDeStatBefore.toInode(),
            liveExtInodeBefore = liveExtStatBefore.toInode(),
            targetCeInodeBefore = targetCeInode,
            targetDeInodeBefore = targetDeInode,
            targetExtInodeBefore = targetExtInode
        )

        // JOURNALED: write fsynced WAL before the FIRST filesystem mutation!
        val jRc = journalStore.write(journal)
        if (jRc != FileSystem.ERR_OK) {
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            return@withLock fail(onStage, "Could not save recovery record", fs.errnoName(jRc), "No account data was moved.")
        }
        onStage(SwitchStage.JOURNALED)
        crashHook("SWITCH_JOURNALED")

        // Quarantine empty recreated folders instead of treating them as account data.
        if (emptyCeRecreated) {
            qCeTrash = trashManager.newTrashId(clockMs())
            val qrc = trashManager.moveDirToTrash(liveCe, "ce", qCeTrash, "quarantine")
            if (qrc == FileSystem.ERR_OK) {
                trashManager.writeTrashManifest(
                    TrashItem(
                        trashId = qCeTrash,
                        origin = TrashOrigin.QUARANTINED_EMPTY,
                        packageName = safePkg,
                        slotId = fromId,
                        displayName = "Empty data folder (${fromSlot.name})",
                        hasCe = true, hasDe = false, hasExt = false,
                        sizeBytes = 0L, createdAtMs = clockMs(), expiresAtMs = clockMs() + TrashManager.RETENTION_MS
                    )
                )
                journal = journal.copy(quarantinedCeTrashId = qCeTrash)
                val qjRc = journalStore.write(journal)
                if (qjRc != FileSystem.ERR_OK) {
                    return@withLock fail(onStage, "Could not save recovery record", fs.errnoName(qjRc), "Switch stopped safely.", qjRc)
                }
            }
        }
        if (emptyDeRecreated) {
            qDeTrash = trashManager.newTrashId(clockMs())
            val qrc = trashManager.moveDirToTrash(liveDe, "de", qDeTrash, "quarantine")
            if (qrc == FileSystem.ERR_OK) {
                trashManager.writeTrashManifest(
                    TrashItem(
                        trashId = qDeTrash,
                        origin = TrashOrigin.QUARANTINED_EMPTY,
                        packageName = safePkg,
                        slotId = fromId,
                        displayName = "Empty protected folder (${fromSlot.name})",
                        hasCe = false, hasDe = true, hasExt = false,
                        sizeBytes = 0L, createdAtMs = clockMs(), expiresAtMs = clockMs() + TrashManager.RETENTION_MS
                    )
                )
                journal = journal.copy(quarantinedDeTrashId = qDeTrash)
                val qjRc = journalStore.write(journal)
                if (qjRc != FileSystem.ERR_OK) {
                    return@withLock fail(onStage, "Could not save recovery record", fs.errnoName(qjRc), "Switch stopped safely.", qjRc)
                }
            }
        }

        // PARKED + ACTIVATED:
        // Use atomic RENAME_EXCHANGE per scope when BOTH live & target exist and exchange is verified;
        // otherwise use journaled two-rename with RENAME_NOREPLACE.
        val ceSwap = performScopeSwap(
            live = liveCe,
            parkedFrom = fromCe,
            parkedTo = toCe,
            allowExchange = gate.exchangeSupportedCe,
            uid = freshUid,
            ctx = ceCtx,
            onParked = {
                journal = journal.copy(phase = "PARKED", ceParked = true)
                journalStore.write(journal)
            },
            onActivated = {
                journal = journal.copy(ceParked = fs.lstat(fromCe).exists, ceActivated = true)
                journalStore.write(journal)
            }
        )
        if (ceSwap.isFailure) {
            val err = ceSwap.exceptionOrNull()!!
            if (err is JournalWriteException) {
                return@withLock fail(
                    onStage,
                    "Could not save recovery record",
                    err.message.orEmpty(),
                    "Switch stopped safely. Restart TwinSpace to recover.",
                    err.errno
                )
            }
            val errCode = (err as? ErrnoException)?.errno ?: 0
            val guard = recoveryEngine.ensureSafeToProceed()
            if (guard is EngineResult.Err) {
                onStage(SwitchStage.FAILED)
                return@withLock guard
            }
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            return@withLock fail(
                onStage,
                "Switch stopped safely",
                "Could not move app data: ${err.message}",
                "Previous account restored. No files were copied or deleted.",
                errCode
            )
        }
        onStage(SwitchStage.PARKED)
        crashHook("SWITCH_PARKED")

        val deSwap = performScopeSwap(
            live = liveDe,
            parkedFrom = fromDe,
            parkedTo = toDe,
            allowExchange = gate.exchangeSupportedDe,
            uid = freshUid,
            ctx = deCtx,
            onParked = {
                journal = journal.copy(deParked = true)
                journalStore.write(journal)
            },
            onActivated = {
                journal = journal.copy(deParked = fs.lstat(fromDe).exists, deActivated = true)
                journalStore.write(journal)
            }
        )
        if (deSwap.isFailure) {
            val err = deSwap.exceptionOrNull()!!
            if (err is JournalWriteException) {
                return@withLock fail(
                    onStage,
                    "Could not save recovery record",
                    err.message.orEmpty(),
                    "Switch stopped safely. Restart TwinSpace to recover.",
                    err.errno
                )
            }
            val errCode = (err as? ErrnoException)?.errno ?: 0
            val guard = recoveryEngine.ensureSafeToProceed()
            if (guard is EngineResult.Err) {
                onStage(SwitchStage.FAILED)
                return@withLock guard
            }
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            return@withLock fail(
                onStage,
                "Switch stopped safely",
                "Could not move protected app data: ${err.message}",
                "Previous account restored. No files were copied or deleted.",
                errCode
            )
        }

        if (swapExt) {
            val extSwap = performScopeSwap(
                live = liveExt,
                parkedFrom = fromExt,
                parkedTo = toExt,
                allowExchange = gate.exchangeSupportedExt,
                uid = freshUid,
                ctx = extCtx,
                onParked = {
                    journal = journal.copy(extParked = true)
                    journalStore.write(journal)
                },
                onActivated = {
                    journal = journal.copy(extParked = fs.lstat(fromExt).exists, extActivated = true)
                    journalStore.write(journal)
                }
            )
            if (extSwap.isFailure) {
                val err = extSwap.exceptionOrNull()!!
                if (err is JournalWriteException) {
                    return@withLock fail(
                        onStage,
                        "Could not save recovery record",
                        err.message.orEmpty(),
                        "Switch stopped safely. Restart TwinSpace to recover.",
                        err.errno
                    )
                }
                val errCode = (err as? ErrnoException)?.errno ?: 0
                val guard = recoveryEngine.ensureSafeToProceed()
                if (guard is EngineResult.Err) {
                    onStage(SwitchStage.FAILED)
                    return@withLock guard
                }
                if (wasEnabledBefore) fs.enablePackage(safePkg)
                return@withLock fail(
                    onStage,
                    "Switch stopped safely",
                    "Could not move external app data: ${err.message}",
                    "Previous account restored. No files were copied or deleted.",
                    errCode
                )
            }
        }

        journal = journal.copy(
            phase = "ACTIVATED",
            ceActivated = true,
            deActivated = true,
            extActivated = swapExt
        )
        val actJournalRc = journalStore.write(journal)
        if (actJournalRc != FileSystem.ERR_OK) {
            return@withLock fail(onStage, "Could not save recovery record", fs.errnoName(actJournalRc), "Switch stopped safely. Restart TwinSpace to recover.", actJournalRc)
        }
        onStage(SwitchStage.ACTIVATED)
        crashHook("SWITCH_ACTIVATED")

        // LABELED: only recursively chown/relabel when UID changed (target reinstalled),
        // fresh folder was created, or root folder context/owner doesn't match.
        onStage(SwitchStage.LABELED)
        val needCeRelabel = toSlot.lastKnownUid != freshUid ||
            targetCeInode == null ||
            fs.lstat(liveCe).uid != freshUid ||
            (ceCtx.isNotBlank() && fs.getSelinuxContext(liveCe) != ceCtx)
        val needDeRelabel = toSlot.lastKnownUid != freshUid ||
            targetDeInode == null ||
            fs.lstat(liveDe).uid != freshUid ||
            (deCtx.isNotBlank() && fs.getSelinuxContext(liveDe) != deCtx)

        if (needCeRelabel) {
            TreeOps.relabelRecursive(fs, liveCe, freshUid, freshUid, ceCtx)
        }
        if (needDeRelabel) {
            TreeOps.relabelRecursive(fs, liveDe, freshUid, freshUid, deCtx)
        }
        if (swapExt && fs.lstat(liveExt).isDir && extCtx.isNotBlank()) {
            if (fs.getSelinuxContext(liveExt) != extCtx) {
                fs.lsetSelinuxContext(liveExt, extCtx)
            }
        }
        journal = journal.copy(phase = "LABELED")
        val lblJournalRc = journalStore.write(journal)
        if (lblJournalRc != FileSystem.ERR_OK) {
            return@withLock fail(onStage, "Could not save recovery record", fs.errnoName(lblJournalRc), "Switch stopped safely. Restart TwinSpace to recover.", lblJournalRc)
        }
        crashHook("SWITCH_LABELED")

        // VERIFIED: confirm live dirs exist and match intended device+inode (when previously parked).
        onStage(SwitchStage.VERIFIED)
        val liveCeAfter = fs.lstat(liveCe)
        val liveDeAfter = fs.lstat(liveDe)
        val ceOk = liveCeAfter.isDir && (targetCeInode == null || liveCeAfter.toInode() == targetCeInode)
        val deOk = liveDeAfter.isDir && (targetDeInode == null || liveDeAfter.toInode() == targetDeInode)
        val parkedCeAfter = fs.lstat(fromCe)
        val parkedDeAfter = fs.lstat(fromDe)
        val parkedOk = (!emptyCeRecreated && liveCeStatBefore.isDir).let { if (it) parkedCeAfter.toInode() == liveCeStatBefore.toInode() else true } &&
            (!emptyDeRecreated && liveDeStatBefore.isDir).let { if (it) parkedDeAfter.toInode() == liveDeStatBefore.toInode() else true }

        if (!ceOk || !deOk || !parkedOk) {
            val guard = recoveryEngine.ensureSafeToProceed()
            if (guard is EngineResult.Err) {
                onStage(SwitchStage.FAILED)
                return@withLock guard
            }
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            return@withLock fail(
                onStage,
                "Verification failed",
                "Folder identity check did not match after moving.",
                "Run Recovery in Settings → Diagnostics."
            )
        }

        journal = journal.copy(phase = "VERIFIED")
        val verJournalRc = journalStore.write(journal)
        if (verJournalRc != FileSystem.ERR_OK) {
            return@withLock fail(onStage, "Could not save recovery record", fs.errnoName(verJournalRc), "Switch stopped safely. Restart TwinSpace to recover.", verJournalRc)
        }
        crashHook("SWITCH_VERIFIED")

        // COMMITTED: write metadata atomically, clear journal, re-enable app ONLY if enabled before.
        val now = clockMs()
        val updatedMeta = meta.copy(
            activeSlotId = toId,
            slots = meta.slots.map { slot ->
                when (slot.id) {
                    toId -> slot.copy(
                        isActive = true,
                        lastKnownUid = freshUid,
                        lastCeContext = ceCtx,
                        lastDeContext = deCtx,
                        lastExtContext = if (swapExt) extCtx else slot.lastExtContext,
                        ceInode = liveCeAfter.toInode(),
                        deInode = liveDeAfter.toInode(),
                        extInode = if (swapExt) fs.lstat(liveExt).toInode() else slot.extInode,
                        lastUsedAtMs = now
                    )
                    fromId -> slot.copy(
                        isActive = false,
                        ceInode = parkedCeAfter.toInode(),
                        deInode = parkedDeAfter.toInode(),
                        extInode = if (swapExt) fs.lstat(fromExt).toInode() else slot.extInode
                    )
                    else -> slot.copy(isActive = false)
                }
            }
        )
        val metaRc = metadataStore.write(updatedMeta)
        if (metaRc != FileSystem.ERR_OK) {
            return@withLock fail(
                onStage,
                "Could not save account state",
                fs.errnoName(metaRc),
                "Your data was switched; restart TwinSpace to recover."
            )
        }

        crashHook("SWITCH_META_WRITTEN")
        if (wasEnabledBefore) {
            fs.enablePackage(safePkg)
        }
        val clearRc = journalStore.clear()
        if (clearRc != FileSystem.ERR_OK) {
            return@withLock fail(
                onStage,
                "Could not clear recovery record",
                fs.errnoName(clearRc),
                "Switch finished; restart TwinSpace to finish cleanup.",
                clearRc
            )
        }
        onStage(SwitchStage.COMMITTED)

        if (wasEnabledBefore && launchAfter) {
            fs.launchPackage(safePkg)
        }

        EngineResult.Ok(updatedMeta, durationMs = elapsedMs(startedNs), warning = extWarning)
    }

    private fun switchAccountBindMount(
        safePkg: String,
        meta: AppMetadata,
        toId: String,
        launchAfter: Boolean,
        gate: ProbeGateState,
        startedNs: Long,
        onStage: (SwitchStage) -> Unit
    ): EngineResult<AppMetadata> {
        val fromId = meta.activeSlotId
        val toSlot = meta.slots.firstOrNull { it.id == toId }
            ?: return fail(onStage, "Account not found", "Target account no longer exists.", "Refresh your accounts.")

        val liveCe = paths.liveCe(safePkg)
        val liveDe = paths.liveDe(safePkg)
        val liveExt = paths.liveExt(safePkg)
        val toCe = paths.bindSlotCe(safePkg, toId)
        val toDe = paths.bindSlotDe(safePkg, toId)
        val toExt = paths.bindSlotExt(safePkg, toId)

        val currentZygoteCe = fs.statInZygote(liveCe).toInode()
        val currentZygoteDe = fs.statInZygote(liveDe).toInode()
        val liveCeInode = fs.lstat(liveCe).toInode()
        val targetAlreadyMounted = if (toId == "main") {
            currentZygoteCe != null && currentZygoteDe != null && meta.slots.none { slot ->
                slot.id != "main" && (
                    fs.lstat(paths.bindSlotCe(safePkg, slot.id)).toInode() == currentZygoteCe ||
                        fs.lstat(paths.bindSlotDe(safePkg, slot.id)).toInode() == currentZygoteDe
                    )
            }
        } else {
            val toCeInode = fs.lstat(toCe).toInode()
            val toDeInode = fs.lstat(toDe).toInode()
            toCeInode != null && toDeInode != null &&
                currentZygoteCe == toCeInode && currentZygoteDe == toDeInode
        }
        if (fromId == toId && targetAlreadyMounted) {
            onStage(SwitchStage.COMMITTED)
            if (launchAfter) fs.launchPackage(safePkg)
            return EngineResult.Ok(meta, durationMs = elapsedMs(startedNs))
        }

        val freshUid = fs.getPackageUid(safePkg)
        if (freshUid <= 10000) {
            return fail(
                onStage,
                "App not installed",
                "Could not read app UID for $safePkg.",
                "Reinstall the app before switching accounts."
            )
        }

        val useExtMount = toId != "main" && toSlot.includeExternal && gate.canIsolateExternalBindMount
        val extWarning = if (toId != "main" && toSlot.includeExternal && !gate.canIsolateExternalBindMount) {
            "Switched without external files because the external bind-mount check did not pass."
        } else null

        val checkPaths = buildList {
            add(liveCe); add(liveDe); add(liveExt)
            if (toId != "main") {
                add(paths.bindSlotRoot(safePkg, toId))
                add(toCe); add(toDe)
                if (useExtMount) add(toExt)
            }
        }
        for (p in checkPaths) {
            if (fs.lstat(p).isSymlink) {
                return fail(
                    onStage,
                    "Unsafe folder link",
                    "Detected a symlink at $p.",
                    "Switching stopped to protect your data."
                )
            }
        }

        val ceCtx = fs.getSelinuxContext(liveCe)
        val deCtx = fs.getSelinuxContext(liveDe)
        val extCtx = if (useExtMount) fs.getSelinuxContext(liveExt) else ""
        val wasEnabledBefore = fs.isPackageEnabled(safePkg)

        val initialJournal = JournalEntry(
            opId = "swb_${clockMs()}_${(1000..9999).random()}",
            operation = JournalOperation.SWITCH,
            packageName = safePkg,
            fromSlotId = fromId,
            toSlotId = toId,
            phase = "LOCKING",
            wasEnabledBefore = wasEnabledBefore,
            swapExt = useExtMount,
            capturedUid = freshUid,
            capturedCeCtx = ceCtx,
            capturedDeCtx = deCtx,
            capturedExtCtx = extCtx,
            liveCeInodeBefore = liveCeInode,
            liveDeInodeBefore = fs.lstat(liveDe).toInode(),
            switchMode = SwitchEngineMode.BIND_MOUNT,
            startedAtMs = clockMs()
        )
        val lockRc = journalStore.write(initialJournal)
        if (lockRc != FileSystem.ERR_OK) {
            return fail(onStage, "Could not save recovery record", fs.errnoName(lockRc), "No mount was changed.", lockRc)
        }

        onStage(SwitchStage.LOCKED)
        if (wasEnabledBefore) fs.disablePackage(safePkg)
        fs.forceStopPackage(safePkg)
        var attempts = 0
        while (fs.isProcessRunningForUid(freshUid) && attempts < 20) {
            Thread.sleep(50L)
            fs.forceStopPackage(safePkg)
            attempts++
        }
        if (fs.isProcessRunningForUid(freshUid)) {
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            journalStore.clear()
            return fail(
                onStage,
                "App is still running",
                "Could not stop all background processes for $safePkg.",
                "Close the app manually and try again."
            )
        }
        crashHook("SWITCH_LOCKED")

        if (toId != "main") {
            val travRc = metadataStore.ensureBindTraversalDirs(safePkg)
            if (travRc != FileSystem.ERR_OK) {
                if (wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
                return fail(onStage, "Could not prepare vault folder", fs.errnoName(travRc), "Check root permissions.", travRc)
            }
            val slotRoot = paths.bindSlotRoot(safePkg, toId)
            val rootSt = fs.lstat(slotRoot)
            if (!rootSt.exists) {
                val rRc = fs.mkdirSingle(slotRoot, 0b111_001_001)
                if (rRc != FileSystem.ERR_OK && rRc != FileSystem.ERR_EEXIST) {
                    if (wasEnabledBefore) fs.enablePackage(safePkg)
                    journalStore.clear()
                    return fail(onStage, "Could not create account slot", fs.errnoName(rRc), "Check storage permissions.", rRc)
                }
            }
            fs.lchownNoFollow(slotRoot, 0, 0)
            fs.chmodNoFollow(slotRoot, 0b111_001_001)

            val ceCreated = !fs.lstat(toCe).exists
            if (ceCreated) {
                val rc = fs.mkdirSingle(toCe, 0b111_000_000)
                if (rc != FileSystem.ERR_OK && !fs.lstat(toCe).isDir) {
                    if (wasEnabledBefore) fs.enablePackage(safePkg)
                    journalStore.clear()
                    return fail(onStage, "Could not create CE folder", fs.errnoName(rc), "Check storage permissions.", rc)
                }
            }
            val deCreated = !fs.lstat(toDe).exists
            if (deCreated) {
                val rc = fs.mkdirSingle(toDe, 0b111_000_000)
                if (rc != FileSystem.ERR_OK && !fs.lstat(toDe).isDir) {
                    if (wasEnabledBefore) fs.enablePackage(safePkg)
                    journalStore.clear()
                    return fail(onStage, "Could not create DE folder", fs.errnoName(rc), "Check storage permissions.", rc)
                }
            }

            onStage(SwitchStage.LABELED)
            val needCeRelabel = toSlot.lastKnownUid != freshUid || ceCreated ||
                fs.lstat(toCe).uid != freshUid ||
                (ceCtx.isNotBlank() && fs.getSelinuxContext(toCe) != ceCtx)
            if (needCeRelabel) {
                TreeOps.relabelRecursive(fs, toCe, freshUid, freshUid, ceCtx)
            }
            val needDeRelabel = toSlot.lastKnownUid != freshUid || deCreated ||
                fs.lstat(toDe).uid != freshUid ||
                (deCtx.isNotBlank() && fs.getSelinuxContext(toDe) != deCtx)
            if (needDeRelabel) {
                TreeOps.relabelRecursive(fs, toDe, freshUid, freshUid, deCtx)
            }
            if (useExtMount) {
                if (!fs.lstat(toExt).exists) {
                    fs.mkdirSingle(toExt, 0b111_111_001)
                }
                val liveExtSt = fs.lstat(liveExt)
                if (liveExtSt.isDir) {
                    fs.lchownNoFollow(toExt, liveExtSt.uid, liveExtSt.gid)
                    if (extCtx.isNotBlank()) fs.lsetSelinuxContext(toExt, extCtx)
                }
            }
        }

        val applyingJournal = initialJournal.copy(
            phase = "BIND_APPLYING",
            targetCeInodeBefore = if (toId == "main") liveCeInode else fs.lstat(toCe).toInode(),
            targetDeInodeBefore = if (toId == "main") fs.lstat(liveDe).toInode() else fs.lstat(toDe).toInode()
        )
        val applyJRc = journalStore.write(applyingJournal)
        if (applyJRc != FileSystem.ERR_OK) {
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            return fail(onStage, "Could not save recovery record", fs.errnoName(applyJRc), "No mount was changed.", applyJRc)
        }
        onStage(SwitchStage.JOURNALED)
        crashHook("SWITCH_JOURNALED")

        onStage(SwitchStage.ACTIVATED)
        if (toId == "main") {
            fs.unmountNamespaces(liveExt, includeDataAlias = false, includeExtTargets = true)
            val unDe = fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
            val unCe = fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)
            if (unCe != FileSystem.ERR_OK || unDe != FileSystem.ERR_OK) {
                val errRc = if (unCe != FileSystem.ERR_OK) unCe else unDe
                if (wasEnabledBefore) fs.enablePackage(safePkg)
                return fail(onStage, "Could not unmount account", fs.errnoName(errRc), "Rebooting restores Main safely.", errRc)
            }
        } else {
            fs.unmountNamespaces(liveExt, includeDataAlias = false, includeExtTargets = true)
            val mountCe = fs.bindMountNamespaces(toCe, liveCe, includeDataAlias = true, includeExtTargets = false)
            if (mountCe != FileSystem.ERR_OK) {
                fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)
                fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
                if (wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
                return fail(onStage, "Bind-mount failed", fs.errnoName(mountCe), "Main account remains untouched.", mountCe)
            }
            val mountDe = fs.bindMountNamespaces(toDe, liveDe, includeDataAlias = false, includeExtTargets = false)
            if (mountDe != FileSystem.ERR_OK) {
                fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)
                fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
                if (wasEnabledBefore) fs.enablePackage(safePkg)
                journalStore.clear()
                return fail(onStage, "Protected bind-mount failed", fs.errnoName(mountDe), "Main account remains untouched.", mountDe)
            }
            if (useExtMount && fs.lstat(liveExt).isDir && fs.lstat(toExt).isDir) {
                fs.bindMountNamespaces(toExt, liveExt, includeDataAlias = false, includeExtTargets = true)
            }
        }
        crashHook("SWITCH_ACTIVATED")

        onStage(SwitchStage.VERIFIED)
        val zygoteCeAfter = fs.statInZygote(liveCe)
        val zygoteDeAfter = fs.statInZygote(liveDe)
        val expectedCeIno = if (toId == "main") fs.lstat(liveCe).toInode() else fs.lstat(toCe).toInode()
        val expectedDeIno = if (toId == "main") fs.lstat(liveDe).toInode() else fs.lstat(toDe).toInode()

        val stillMountedToSecondary = toId == "main" && meta.slots.any { slot ->
            slot.id != "main" && (
                fs.lstat(paths.bindSlotCe(safePkg, slot.id)).toInode() == zygoteCeAfter.toInode() ||
                    fs.lstat(paths.bindSlotDe(safePkg, slot.id)).toInode() == zygoteDeAfter.toInode()
                )
        }

        if (!zygoteCeAfter.isDir || !zygoteDeAfter.isDir ||
            zygoteCeAfter.toInode() != expectedCeIno ||
            zygoteDeAfter.toInode() != expectedDeIno ||
            stillMountedToSecondary
        ) {
            fs.unmountNamespaces(liveExt, includeDataAlias = false, includeExtTargets = true)
            fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
            fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)
            if (wasEnabledBefore) fs.enablePackage(safePkg)
            journalStore.clear()
            return fail(
                onStage,
                "Mount verification failed",
                "App namespace did not see the selected account folder.",
                "Main remains untouched. Reboot or check Diagnostics."
            )
        }
        crashHook("SWITCH_VERIFIED")

        val now = clockMs()
        val updatedMeta = meta.copy(
            activeSlotId = toId,
            slots = meta.slots.map { slot ->
                when (slot.id) {
                    toId -> slot.copy(
                        isActive = true,
                        lastKnownUid = freshUid,
                        lastCeContext = ceCtx,
                        lastDeContext = deCtx,
                        lastExtContext = if (useExtMount) extCtx else slot.lastExtContext,
                        ceInode = expectedCeIno,
                        deInode = expectedDeIno,
                        extInode = if (useExtMount) fs.lstat(toExt).toInode() else slot.extInode,
                        lastUsedAtMs = now
                    )
                    else -> slot.copy(isActive = false)
                }
            }
        )
        val metaRc = metadataStore.write(updatedMeta)
        if (metaRc != FileSystem.ERR_OK) {
            return fail(
                onStage,
                "Could not save account state",
                fs.errnoName(metaRc),
                "Run Recovery in Settings → Diagnostics.",
                metaRc
            )
        }
        crashHook("SWITCH_META_WRITTEN")
        if (wasEnabledBefore) fs.enablePackage(safePkg)
        val clearRc = journalStore.clear()
        if (clearRc != FileSystem.ERR_OK) {
            return fail(
                onStage,
                "Could not clear recovery record",
                fs.errnoName(clearRc),
                "Switch finished; restart TwinSpace to finish cleanup.",
                clearRc
            )
        }
        onStage(SwitchStage.COMMITTED)
        if (wasEnabledBefore && launchAfter) {
            fs.launchPackage(safePkg)
        }
        return EngineResult.Ok(updatedMeta, durationMs = elapsedMs(startedNs), warning = extWarning)
    }

    /**
     * Resets an account by moving its data to Trash by rename and creating an empty folder.
     * NEVER calls `pm clear` (so Keystore keys shared by other accounts are preserved).
     */
    suspend fun resetAccount(
        packageName: String,
        slotId: String
    ): EngineResult<TrashItem?> = globalLock.withLock {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick a valid app.") }
        val safeSlot = runCatching { Validators.validateSlotId(slotId) }
            .getOrElse { return@withLock EngineResult.Err("Invalid account", it.message.orEmpty(), "Refresh the list.") }

        val gate = probeGateProvider()
        if (!gate.canMutateAccounts) {
            return@withLock EngineResult.Err("Reset blocked", gate.blockReason().orEmpty(), "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock EngineResult.Err("App not found", "$safePkg metadata is missing.", "Refresh the list.")
        gate.blockReasonFor(meta.switchMode)?.let { reason ->
            return@withLock EngineResult.Err("Reset blocked", reason, "Run the compatibility check first.")
        }
        val slot = meta.slots.firstOrNull { it.id == safeSlot }
            ?: return@withLock EngineResult.Err("Account not found", "Selected account no longer exists.", "Refresh the list.")

        if (meta.switchMode == SwitchEngineMode.BIND_MOUNT && safeSlot == "main" && meta.activeSlotId != "main") {
            return@withLock EngineResult.Err(
                "Switch to Main first",
                "Main is currently hidden beneath the active account mount.",
                "Switch to Main before resetting Main's data."
            )
        }

        if (meta.switchMode == SwitchEngineMode.BIND_MOUNT && safeSlot != "main") {
            val wasMounted = meta.activeSlotId == safeSlot
            val slotRoot = paths.bindSlotRoot(safePkg, safeSlot)
            val cePath = paths.bindSlotCe(safePkg, safeSlot)
            val dePath = paths.bindSlotDe(safePkg, safeSlot)
            val extPath = paths.bindSlotExt(safePkg, safeSlot)
            val rootSt = fs.lstat(slotRoot)
            if (rootSt.isSymlink || fs.lstat(cePath).isSymlink || fs.lstat(dePath).isSymlink || fs.lstat(extPath).isSymlink) {
                return@withLock EngineResult.Err("Unsafe folder link", "Detected a symlink in account folders.", "Reset stopped safely.")
            }
            if (rootSt.exists && !rootSt.isDir) {
                return@withLock EngineResult.Err("Unexpected folder state", "Expected a directory for $safePkg account data.", "Reset stopped safely.")
            }
            val wasEnabledBefore = if (wasMounted) fs.isPackageEnabled(safePkg) else false
            val trashId = trashManager.newTrashId(clockMs())
            val resetJournalRc = journalStore.write(
                JournalEntry(
                    opId = UUID.randomUUID().toString().replace("-", "").take(12),
                    operation = JournalOperation.RESET,
                    packageName = safePkg,
                    fromSlotId = safeSlot,
                    phase = if (wasMounted) "RESET_ACTIVE" else "RESET_PARKED",
                    wasEnabledBefore = wasEnabledBefore,
                    swapExt = slot.includeExternal && gate.canIsolateExternalBindMount,
                    liveCeInodeBefore = rootSt.takeIf { it.isDir }?.toInode(),
                    trashId = trashId,
                    switchMode = SwitchEngineMode.BIND_MOUNT,
                    startedAtMs = clockMs()
                )
            )
            if (resetJournalRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Could not save recovery record", fs.errnoName(resetJournalRc), "No data was moved.", resetJournalRc)
            }
            if (wasMounted) {
                if (wasEnabledBefore) fs.disablePackage(safePkg)
                fs.forceStopPackage(safePkg)
                fs.unmountNamespaces(paths.liveExt(safePkg), includeDataAlias = false, includeExtTargets = true)
                fs.unmountNamespaces(paths.liveDe(safePkg), includeDataAlias = false, includeExtTargets = false)
                fs.unmountNamespaces(paths.liveCe(safePkg), includeDataAlias = true, includeExtTargets = false)
            }
            val sizeBytes = TreeOps.computeDirSize(fs, slotRoot)
            val hasCe = fs.lstat(cePath).isDir
            val hasDe = fs.lstat(dePath).isDir
            val hasExt = fs.lstat(extPath).isDir
            var moved = false
            if (rootSt.isDir) {
                val rc = trashManager.moveDirToTrash(slotRoot, "bind_slot", trashId, "slot")
                if (rc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err("Reset paused safely", fs.errnoName(rc), "Run Recovery in Settings → Diagnostics.", rc)
                }
                moved = true
            }
            val item = if (moved) {
                val now = clockMs()
                val manifest = TrashItem(
                    trashId = trashId,
                    origin = TrashOrigin.RESET_DATA,
                    packageName = safePkg,
                    slotId = safeSlot,
                    displayName = "${slot.name} (reset)",
                    hasCe = hasCe,
                    hasDe = hasDe,
                    hasExt = hasExt,
                    sizeBytes = sizeBytes,
                    createdAtMs = now,
                    expiresAtMs = now + TrashManager.RETENTION_MS,
                    isBindVault = true
                )
                val mRc = trashManager.writeTrashManifest(manifest)
                if (mRc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err("Reset paused safely", "Could not save Trash record: ${fs.errnoName(mRc)}", "Run Recovery in Diagnostics.", mRc)
                }
                manifest
            } else null

            val newActiveId = if (wasMounted) "main" else meta.activeSlotId
            val metaRc = metadataStore.write(
                meta.copy(
                    activeSlotId = newActiveId,
                    slots = meta.slots.map { s ->
                        when (s.id) {
                            safeSlot -> s.copy(
                                isActive = false,
                                cachedSizeBytes = 0L,
                                ceInode = null,
                                deInode = null,
                                extInode = null
                            )
                            newActiveId -> s.copy(isActive = true)
                            else -> s.copy(isActive = false)
                        }
                    }
                )
            )
            if (metaRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Could not save account state", fs.errnoName(metaRc), "Run Recovery in Diagnostics.", metaRc)
            }
            if (wasMounted && wasEnabledBefore) fs.enablePackage(safePkg)
            val clearRc = journalStore.clear()
            if (clearRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Could not clear recovery record", fs.errnoName(clearRc), "Run Recovery in Diagnostics to finish cleanup.", clearRc)
            }
            return@withLock EngineResult.Ok(item)
        }

        val isActive = meta.activeSlotId == safeSlot
        val wasEnabledBefore = if (isActive) fs.isPackageEnabled(safePkg) else false
        val uid = fs.getPackageUid(safePkg)
        val trashId = trashManager.newTrashId(clockMs())
        val cePath = if (isActive) paths.liveCe(safePkg) else paths.slotCe(safePkg, safeSlot)
        val dePath = if (isActive) paths.liveDe(safePkg) else paths.slotDe(safePkg, safeSlot)
        val extPath = if (isActive) paths.liveExt(safePkg) else paths.slotExt(safePkg, safeSlot)
        val doExt = slot.includeExternal && gate.canIsolateExternalFor(meta.switchMode)

        val ceStatBefore = fs.lstat(cePath)
        val deStatBefore = fs.lstat(dePath)
        val extStatBefore = if (doExt) fs.lstat(extPath) else FileSystem.Stat(FileSystem.ERR_ENOENT)
        if (ceStatBefore.isSymlink || deStatBefore.isSymlink || extStatBefore.isSymlink) {
            return@withLock EngineResult.Err(
                "Unsafe folder link",
                "Detected a symlink in account folders for $safePkg.",
                "Reset stopped to protect your data."
            )
        }
        if ((ceStatBefore.exists && !ceStatBefore.isDir) ||
            (deStatBefore.exists && !deStatBefore.isDir) ||
            (extStatBefore.exists && !extStatBefore.isDir)
        ) {
            return@withLock EngineResult.Err(
                "Unexpected folder state",
                "Expected a directory for $safePkg account data.",
                "Reset stopped safely."
            )
        }

        val ceCtx = if (isActive) fs.getSelinuxContext(cePath).ifBlank { slot.lastCeContext } else ""
        val deCtx = if (isActive) fs.getSelinuxContext(dePath).ifBlank { slot.lastDeContext } else ""

        // Write WAL BEFORE disabling package or mutating any directory.
        val journal = JournalEntry(
            opId = UUID.randomUUID().toString().replace("-", "").take(12),
            operation = JournalOperation.RESET,
            packageName = safePkg,
            fromSlotId = safeSlot,
            phase = if (isActive) "RESET_ACTIVE" else "RESET_PARKED",
            wasEnabledBefore = wasEnabledBefore,
            swapExt = doExt,
            capturedUid = uid,
            capturedCeCtx = ceCtx,
            capturedDeCtx = deCtx,
            liveCeInodeBefore = ceStatBefore.takeIf { it.isDir }?.toInode(),
            liveDeInodeBefore = deStatBefore.takeIf { it.isDir }?.toInode(),
            liveExtInodeBefore = extStatBefore.takeIf { it.isDir }?.toInode(),
            trashId = trashId,
            switchMode = meta.switchMode,
            startedAtMs = clockMs()
        )
        val resetJournalRc = journalStore.write(journal)
        if (resetJournalRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not save recovery record",
                fs.errnoName(resetJournalRc),
                "Reset stopped safely. No data was moved.",
                resetJournalRc
            )
        }

        if (isActive) {
            if (wasEnabledBefore) fs.disablePackage(safePkg)
            fs.forceStopPackage(safePkg)
        }

        val sizeBytes = TreeOps.computeDirSize(fs, cePath) +
            TreeOps.computeDirSize(fs, dePath) +
            (if (doExt) TreeOps.computeDirSize(fs, extPath) else 0L)

        var movedCe = false
        var movedDe = false
        var movedExt = false
        if (ceStatBefore.isDir) {
            val rc = trashManager.moveDirToTrash(cePath, "ce", trashId, "data")
            if (rc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Reset paused safely",
                    "Could not move app data to Trash: ${fs.errnoName(rc)}",
                    "Run Recovery in Settings → Diagnostics.",
                    rc
                )
            }
            movedCe = true
        }
        if (deStatBefore.isDir) {
            val rc = trashManager.moveDirToTrash(dePath, "de", trashId, "data")
            if (rc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Reset paused safely",
                    "Could not move protected data to Trash: ${fs.errnoName(rc)}",
                    "Run Recovery in Settings → Diagnostics.",
                    rc
                )
            }
            movedDe = true
        }
        if (doExt && extStatBefore.isDir) {
            val rc = trashManager.moveDirToTrash(extPath, "ext", trashId, "data")
            if (rc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Reset paused safely",
                    "Could not move external data to Trash: ${fs.errnoName(rc)}",
                    "Run Recovery in Settings → Diagnostics.",
                    rc
                )
            }
            movedExt = true
        }

        if (isActive && uid > 10000) {
            val ceMkRc = fs.mkdirSingle(cePath, 0b111_000_000)
            if (ceMkRc != FileSystem.ERR_OK && !fs.lstat(cePath).isDir) {
                return@withLock EngineResult.Err(
                    "Reset paused safely",
                    "Could not create fresh app folder: ${fs.errnoName(ceMkRc)}",
                    "Run Recovery in Settings → Diagnostics.",
                    ceMkRc
                )
            }
            fs.lchownNoFollow(cePath, uid, uid)
            if (ceCtx.isNotBlank()) fs.lsetSelinuxContext(cePath, ceCtx)
            fs.fsyncDir(paths.liveCeRoot)

            val deMkRc = fs.mkdirSingle(dePath, 0b111_000_000)
            if (deMkRc != FileSystem.ERR_OK && !fs.lstat(dePath).isDir) {
                return@withLock EngineResult.Err(
                    "Reset paused safely",
                    "Could not create fresh protected folder: ${fs.errnoName(deMkRc)}",
                    "Run Recovery in Settings → Diagnostics.",
                    deMkRc
                )
            }
            fs.lchownNoFollow(dePath, uid, uid)
            if (deCtx.isNotBlank()) fs.lsetSelinuxContext(dePath, deCtx)
            fs.fsyncDir(paths.liveDeRoot)
        }

        val item = if (movedCe || movedDe || movedExt) {
            val now = clockMs()
            val manifest = TrashItem(
                trashId = trashId,
                origin = TrashOrigin.RESET_DATA,
                packageName = safePkg,
                slotId = safeSlot,
                displayName = "${slot.name} (reset)",
                hasCe = movedCe,
                hasDe = movedDe,
                hasExt = movedExt,
                sizeBytes = sizeBytes,
                createdAtMs = now,
                expiresAtMs = now + TrashManager.RETENTION_MS
            )
            val mRc = trashManager.writeTrashManifest(manifest)
            if (mRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Reset paused safely",
                    "Could not save Trash record: ${fs.errnoName(mRc)}",
                    "Run Recovery in Settings → Diagnostics.",
                    mRc
                )
            }
            manifest
        } else null

        val metaRc = metadataStore.write(
            meta.copy(
                slots = meta.slots.map {
                    if (it.id == safeSlot) it.copy(
                        cachedSizeBytes = 0L,
                        ceInode = if (isActive) fs.lstat(cePath).toInode() else null,
                        deInode = if (isActive) fs.lstat(dePath).toInode() else null,
                        extInode = null
                    ) else it
                }
            )
        )
        if (metaRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not save account state",
                fs.errnoName(metaRc),
                "Run Recovery in Settings → Diagnostics.",
                metaRc
            )
        }
        if (isActive && wasEnabledBefore) fs.enablePackage(safePkg)
        val clearRc = journalStore.clear()
        if (clearRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not clear recovery record",
                fs.errnoName(clearRc),
                "Reset finished; run Recovery in Settings → Diagnostics to finish cleanup.",
                clearRc
            )
        }
        EngineResult.Ok(item)
    }

    /**
     * Deletes a parked account by moving its vault folders into 7-day Trash.
     */
    suspend fun deleteParkedAccount(
        packageName: String,
        slotId: String
    ): EngineResult<TrashItem> = globalLock.withLock {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return@withLock EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick a valid app.") }
        val safeSlot = runCatching { Validators.validateSlotId(slotId) }
            .getOrElse { return@withLock EngineResult.Err("Invalid account", it.message.orEmpty(), "Refresh the list.") }

        val gate = probeGateProvider()
        if (!gate.canMutateAccounts) {
            return@withLock EngineResult.Err("Delete blocked", gate.blockReason().orEmpty(), "Run the compatibility check first.")
        }

        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard

        val meta = metadataStore.readOrRebuild(safePkg)
            ?: return@withLock EngineResult.Err("App not found", "$safePkg metadata is missing.", "Refresh the list.")
        gate.blockReasonFor(meta.switchMode)?.let { reason ->
            return@withLock EngineResult.Err("Delete blocked", reason, "Run the compatibility check first.")
        }
        if (meta.activeSlotId == safeSlot) {
            return@withLock EngineResult.Err(
                "Account is active",
                "Switch to another account before deleting this one.",
                "Tap another account first, then delete."
            )
        }
        val slot = meta.slots.firstOrNull { it.id == safeSlot }
            ?: return@withLock EngineResult.Err("Account not found", "Selected account no longer exists.", "Refresh the list.")

        if (meta.switchMode == SwitchEngineMode.BIND_MOUNT) {
            if (safeSlot == "main") {
                return@withLock EngineResult.Err(
                    "Main stays on-device",
                    "Main account lives directly in your app's data folder and cannot be deleted as a slot.",
                    "Use Reset data if you want to clear Main instead."
                )
            }
            val slotRoot = paths.bindSlotRoot(safePkg, safeSlot)
            val cePath = paths.bindSlotCe(safePkg, safeSlot)
            val dePath = paths.bindSlotDe(safePkg, safeSlot)
            val extPath = paths.bindSlotExt(safePkg, safeSlot)
            val rootSt = fs.lstat(slotRoot)
            if (rootSt.isSymlink || fs.lstat(cePath).isSymlink || fs.lstat(dePath).isSymlink || fs.lstat(extPath).isSymlink) {
                return@withLock EngineResult.Err("Unsafe folder link", "Detected a symlink in parked account folders.", "Delete stopped safely.")
            }
            if (rootSt.exists && !rootSt.isDir) {
                return@withLock EngineResult.Err("Unexpected folder state", "Expected a directory for parked account data.", "Delete stopped safely.")
            }
            val trashId = trashManager.newTrashId(clockMs())
            val delRc = journalStore.write(
                JournalEntry(
                    opId = UUID.randomUUID().toString().replace("-", "").take(12),
                    operation = JournalOperation.DELETE_SLOT,
                    packageName = safePkg,
                    fromSlotId = safeSlot,
                    phase = "JOURNALED",
                    wasEnabledBefore = false,
                    liveCeInodeBefore = rootSt.takeIf { it.isDir }?.toInode(),
                    trashId = trashId,
                    switchMode = SwitchEngineMode.BIND_MOUNT,
                    startedAtMs = clockMs()
                )
            )
            if (delRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Could not save recovery record", fs.errnoName(delRc), "Delete stopped safely.", delRc)
            }
            val sizeBytes = TreeOps.computeDirSize(fs, slotRoot)
            val hasCe = fs.lstat(cePath).isDir
            val hasDe = fs.lstat(dePath).isDir
            val hasExt = fs.lstat(extPath).isDir
            if (rootSt.isDir) {
                val rc = trashManager.moveDirToTrash(slotRoot, "bind_slot", trashId, "slot")
                if (rc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err("Delete paused safely", fs.errnoName(rc), "Run Recovery in Settings → Diagnostics.", rc)
                }
            }
            val now = clockMs()
            val item = TrashItem(
                trashId = trashId,
                origin = TrashOrigin.DELETED_ACCOUNT,
                packageName = safePkg,
                slotId = safeSlot,
                displayName = slot.name,
                hasCe = hasCe,
                hasDe = hasDe,
                hasExt = hasExt,
                sizeBytes = sizeBytes,
                createdAtMs = now,
                expiresAtMs = now + TrashManager.RETENTION_MS,
                isBindVault = true
            )
            val mRc = trashManager.writeTrashManifest(item)
            if (mRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Delete paused safely", "Could not save Trash record: ${fs.errnoName(mRc)}", "Run Recovery in Diagnostics.", mRc)
            }
            val metaRc = metadataStore.write(meta.copy(slots = meta.slots.filterNot { it.id == safeSlot }))
            if (metaRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Could not save account state", fs.errnoName(metaRc), "Run Recovery in Diagnostics.", metaRc)
            }
            val clearRc = journalStore.clear()
            if (clearRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err("Could not clear recovery record", fs.errnoName(clearRc), "Account moved to Trash; run Recovery in Diagnostics.", clearRc)
            }
            return@withLock EngineResult.Ok(item)
        }

        val cePath = paths.slotCe(safePkg, safeSlot)
        val dePath = paths.slotDe(safePkg, safeSlot)
        val extPath = paths.slotExt(safePkg, safeSlot)

        val ceSt = fs.lstat(cePath)
        val deSt = fs.lstat(dePath)
        val extSt = fs.lstat(extPath)
        if (ceSt.isSymlink || deSt.isSymlink || extSt.isSymlink) {
            return@withLock EngineResult.Err(
                "Unsafe folder link",
                "Detected a symlink in parked account folders.",
                "Delete stopped to protect your data."
            )
        }
        if ((ceSt.exists && !ceSt.isDir) || (deSt.exists && !deSt.isDir) || (extSt.exists && !extSt.isDir)) {
            return@withLock EngineResult.Err(
                "Unexpected folder state",
                "Expected a directory for parked account data.",
                "Delete stopped safely."
            )
        }

        val trashId = trashManager.newTrashId(clockMs())
        val deleteJournalRc = journalStore.write(
            JournalEntry(
                opId = UUID.randomUUID().toString().replace("-", "").take(12),
                operation = JournalOperation.DELETE_SLOT,
                packageName = safePkg,
                fromSlotId = safeSlot,
                phase = "JOURNALED",
                wasEnabledBefore = false,
                liveCeInodeBefore = ceSt.takeIf { it.isDir }?.toInode(),
                liveDeInodeBefore = deSt.takeIf { it.isDir }?.toInode(),
                liveExtInodeBefore = extSt.takeIf { it.isDir }?.toInode(),
                trashId = trashId,
                switchMode = meta.switchMode,
                startedAtMs = clockMs()
            )
        )
        if (deleteJournalRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not save recovery record",
                fs.errnoName(deleteJournalRc),
                "Delete stopped safely. No data was moved.",
                deleteJournalRc
            )
        }

        val sizeBytes = TreeOps.computeDirSize(fs, cePath) +
            TreeOps.computeDirSize(fs, dePath) +
            TreeOps.computeDirSize(fs, extPath)

        val hasCe = ceSt.isDir
        val hasDe = deSt.isDir
        val hasExt = extSt.isDir

        if (hasCe) {
            val rc = trashManager.moveDirToTrash(cePath, "ce", trashId, "data")
            if (rc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Delete paused safely",
                    fs.errnoName(rc),
                    "Run Recovery in Settings → Diagnostics.",
                    rc
                )
            }
        }
        if (hasDe) {
            val rc = trashManager.moveDirToTrash(dePath, "de", trashId, "data")
            if (rc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Delete paused safely",
                    fs.errnoName(rc),
                    "Partial move kept safely in Trash. Run Recovery in Diagnostics.",
                    rc
                )
            }
        }
        if (hasExt) {
            val rc = trashManager.moveDirToTrash(extPath, "ext", trashId, "data")
            if (rc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Delete paused safely",
                    fs.errnoName(rc),
                    "Partial move kept safely in Trash. Run Recovery in Diagnostics.",
                    rc
                )
            }
        }

        val now = clockMs()
        val item = TrashItem(
            trashId = trashId,
            origin = TrashOrigin.DELETED_ACCOUNT,
            packageName = safePkg,
            slotId = safeSlot,
            displayName = slot.name,
            hasCe = hasCe,
            hasDe = hasDe,
            hasExt = hasExt,
            sizeBytes = sizeBytes,
            createdAtMs = now,
            expiresAtMs = now + TrashManager.RETENTION_MS
        )
        val mRc = trashManager.writeTrashManifest(item)
        if (mRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Delete paused safely",
                "Could not save Trash record: ${fs.errnoName(mRc)}",
                "Run Recovery in Settings → Diagnostics.",
                mRc
            )
        }
        val metaRc = metadataStore.write(meta.copy(slots = meta.slots.filterNot { it.id == safeSlot }))
        if (metaRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not save account state",
                fs.errnoName(metaRc),
                "Run Recovery in Settings → Diagnostics.",
                metaRc
            )
        }
        val clearRc = journalStore.clear()
        if (clearRc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err(
                "Could not clear recovery record",
                fs.errnoName(clearRc),
                "Account moved to Trash; run Recovery in Diagnostics to finish cleanup.",
                clearRc
            )
        }
        EngineResult.Ok(item)
    }

    /**
     * Removes an app from TwinSpace while keeping the chosen [keepSlotId] live.
     * All other accounts are moved to Trash (never deleted with `rm -rf`).
     */
    suspend fun removeAppKeepAccount(
        packageName: String,
        keepSlotId: String
    ): EngineResult<Int> {
        val safePkg = runCatching { Validators.validatePackageName(packageName) }
            .getOrElse { return EngineResult.Err("Invalid app ID", it.message.orEmpty(), "Pick a valid app.") }
        val safeKeep = runCatching { Validators.validateSlotId(keepSlotId) }
            .getOrElse { return EngineResult.Err("Invalid account", it.message.orEmpty(), "Pick which account to keep.") }

        // Step 1: check gate & metadata
        val preMeta = globalLock.withLock {
            val gate = probeGateProvider()
            if (!gate.canMutateAccounts) {
                return@withLock EngineResult.Err("Remove blocked", gate.blockReason().orEmpty(), "Run the compatibility check first.")
            }
            val guard = recoveryEngine.ensureSafeToProceed()
            if (guard is EngineResult.Err) return@withLock guard
            val loaded = metadataStore.readOrRebuild(safePkg)
            if (loaded != null) {
                gate.blockReasonFor(loaded.switchMode)?.let { reason ->
                    return@withLock EngineResult.Err("Remove blocked", reason, "Run the compatibility check first.")
                }
            }
            EngineResult.Ok(loaded)
        }
        if (preMeta is EngineResult.Err) return preMeta
        val metaBefore = (preMeta as EngineResult.Ok).value
            ?: return EngineResult.Err("App not found", "$safePkg is not managed.", "Refresh the list.")
        if (metaBefore.slots.none { it.id == safeKeep }) {
            return EngineResult.Err("Account not found", "Chosen account does not exist.", "Pick another account.")
        }

        if (metaBefore.switchMode == SwitchEngineMode.BIND_MOUNT) {
            if (metaBefore.activeSlotId != "main") {
                val swMain = switchAccount(safePkg, "main", launchAfter = false)
                if (swMain is EngineResult.Err) return swMain
            }
            return globalLock.withLock {
                val gate = probeGateProvider()
                gate.blockReasonFor(SwitchEngineMode.BIND_MOUNT)?.let { reason ->
                    return@withLock EngineResult.Err("Remove blocked", reason, "Run the compatibility check first.")
                }
                val guard = recoveryEngine.ensureSafeToProceed()
                if (guard is EngineResult.Err) return@withLock guard
                val meta = metadataStore.readOrRebuild(safePkg)
                    ?: return@withLock EngineResult.Err("App not found", "$safePkg is not managed.", "Refresh the list.")

                val liveCe = paths.liveCe(safePkg)
                val liveDe = paths.liveDe(safePkg)
                fs.unmountNamespaces(paths.liveExt(safePkg), includeDataAlias = false, includeExtTargets = true)
                fs.unmountNamespaces(liveDe, includeDataAlias = false, includeExtTargets = false)
                fs.unmountNamespaces(liveCe, includeDataAlias = true, includeExtTargets = false)

                val uid = fs.getPackageUid(safePkg)
                val wasEnabled = fs.isPackageEnabled(safePkg)
                if (safeKeep != "main") {
                    if (wasEnabled) fs.disablePackage(safePkg)
                    fs.forceStopPackage(safePkg)
                    val keepCe = paths.bindSlotCe(safePkg, safeKeep)
                    val keepDe = paths.bindSlotDe(safePkg, safeKeep)
                    val cePart = paths.slotCePart(safePkg, safeKeep)
                    val dePart = paths.slotDePart(safePkg, safeKeep)
                    val ceCtx = fs.getSelinuxContext(liveCe)
                    val deCtx = fs.getSelinuxContext(liveDe)
                    if (fs.lstat(keepCe).isDir) {
                        val cp = TreeOps.copyTreeNoFollow(fs, keepCe, cePart)
                        if (cp.isFailure) {
                            TreeOps.purgeTrashOrPart(fs, cePart, paths)
                            if (wasEnabled) fs.enablePackage(safePkg)
                            return@withLock EngineResult.Err("Copy failed", cp.exceptionOrNull()?.message.orEmpty(), "Main stayed untouched.")
                        }
                    }
                    if (fs.lstat(keepDe).isDir) {
                        val cp = TreeOps.copyTreeNoFollow(fs, keepDe, dePart)
                        if (cp.isFailure) {
                            TreeOps.purgeTrashOrPart(fs, cePart, paths)
                            TreeOps.purgeTrashOrPart(fs, dePart, paths)
                            if (wasEnabled) fs.enablePackage(safePkg)
                            return@withLock EngineResult.Err("Copy failed", cp.exceptionOrNull()?.message.orEmpty(), "Main stayed untouched.")
                        }
                    }
                    val mainTrashId = trashManager.newTrashId(clockMs())
                    val hadMainCe = fs.lstat(liveCe).isDir
                    val hadMainDe = fs.lstat(liveDe).isDir
                    if (hadMainCe) trashManager.moveDirToTrash(liveCe, "ce", mainTrashId, "data")
                    if (hadMainDe) trashManager.moveDirToTrash(liveDe, "de", mainTrashId, "data")
                    if (hadMainCe || hadMainDe) {
                        trashManager.writeTrashManifest(
                            TrashItem(
                                trashId = mainTrashId,
                                origin = TrashOrigin.REMOVED_APP,
                                packageName = safePkg,
                                slotId = "main",
                                displayName = "Main",
                                hasCe = hadMainCe,
                                hasDe = hadMainDe,
                                hasExt = false,
                                sizeBytes = TreeOps.computeDirSize(fs, paths.trashDirCe(mainTrashId)) +
                                    TreeOps.computeDirSize(fs, paths.trashDirDe(mainTrashId)),
                                createdAtMs = clockMs(),
                                expiresAtMs = clockMs() + TrashManager.RETENTION_MS
                            )
                        )
                    }
                    if (fs.lstat(cePart).isDir) {
                        moveNoReplace(cePart, liveCe)
                        if (uid > 10000) TreeOps.relabelRecursive(fs, liveCe, uid, uid, ceCtx)
                    }
                    if (fs.lstat(dePart).isDir) {
                        moveNoReplace(dePart, liveDe)
                        if (uid > 10000) TreeOps.relabelRecursive(fs, liveDe, uid, uid, deCtx)
                    }
                    if (wasEnabled) fs.enablePackage(safePkg)
                }

                val now = clockMs()
                val appTrashId = trashManager.newTrashId(now)
                val bindAppSt = fs.lstat(paths.bindAppDir(safePkg))
                val rJournalRc = journalStore.write(
                    JournalEntry(
                        opId = UUID.randomUUID().toString().replace("-", "").take(12),
                        operation = JournalOperation.REMOVE_APP,
                        packageName = safePkg,
                        fromSlotId = safeKeep,
                        phase = "JOURNALED",
                        wasEnabledBefore = false,
                        liveCeInodeBefore = fs.lstat(liveCe).takeIf { it.isDir }?.toInode(),
                        targetCeInodeBefore = bindAppSt.takeIf { it.isDir }?.toInode(),
                        trashId = appTrashId,
                        switchMode = SwitchEngineMode.BIND_MOUNT,
                        startedAtMs = now
                    )
                )
                if (rJournalRc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err("Could not save recovery record", fs.errnoName(rJournalRc), "Remove stopped safely.", rJournalRc)
                }

                var trashedCount = 0
                val others = meta.slots.filter { it.id != "main" && it.id != safeKeep }
                for (slot in others) {
                    val slotTrashId = trashManager.deterministicTrashId(appTrashId, slot.id)
                    val slotRoot = paths.bindSlotRoot(safePkg, slot.id)
                    if (fs.lstat(slotRoot).isDir) {
                        val sizeBytes = TreeOps.computeDirSize(fs, slotRoot)
                        val hasCe = fs.lstat(paths.bindSlotCe(safePkg, slot.id)).isDir
                        val hasDe = fs.lstat(paths.bindSlotDe(safePkg, slot.id)).isDir
                        val hasExt = fs.lstat(paths.bindSlotExt(safePkg, slot.id)).isDir
                        val rc = trashManager.moveDirToTrash(slotRoot, "bind_slot", slotTrashId, "slot")
                        if (rc != FileSystem.ERR_OK) {
                            return@withLock EngineResult.Err("Remove paused safely", fs.errnoName(rc), "Run Recovery in Diagnostics.", rc)
                        }
                        trashManager.writeTrashManifest(
                            TrashItem(
                                trashId = slotTrashId,
                                origin = TrashOrigin.REMOVED_APP,
                                packageName = safePkg,
                                slotId = slot.id,
                                displayName = slot.name,
                                hasCe = hasCe,
                                hasDe = hasDe,
                                hasExt = hasExt,
                                sizeBytes = sizeBytes,
                                createdAtMs = now,
                                expiresAtMs = now + TrashManager.RETENTION_MS,
                                isBindVault = true
                            )
                        )
                        trashedCount++
                    }
                }
                if (bindAppSt.isDir) {
                    val rc = trashManager.moveDirToTrash(paths.bindAppDir(safePkg), "bind_app", appTrashId, "bind_app")
                    if (rc != FileSystem.ERR_OK) {
                        return@withLock EngineResult.Err("Remove paused safely", fs.errnoName(rc), "Run Recovery in Diagnostics.", rc)
                    }
                }
                val clearRc = journalStore.clear()
                if (clearRc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err("Could not clear recovery record", fs.errnoName(clearRc), "Run Recovery in Diagnostics.", clearRc)
                }
                EngineResult.Ok(trashedCount)
            }
        }

        if (metaBefore.activeSlotId != safeKeep) {
            val sw = switchAccount(safePkg, safeKeep, launchAfter = false)
            if (sw is EngineResult.Err) return sw
        }

        // Step 2: move every other parked account to Trash, then move app vault folder to Trash.
        return globalLock.withLock {
            val gate = probeGateProvider()
            gate.blockReasonFor(SwitchEngineMode.RENAME)?.let { reason ->
                return@withLock EngineResult.Err("Remove blocked", reason, "Run the compatibility check first.")
            }
            val guard = recoveryEngine.ensureSafeToProceed()
            if (guard is EngineResult.Err) return@withLock guard
            val meta = metadataStore.readOrRebuild(safePkg)
                ?: return@withLock EngineResult.Err("App not found", "$safePkg is not managed.", "Refresh the list.")
            if (meta.activeSlotId != safeKeep) {
                return@withLock EngineResult.Err(
                    "Active account changed",
                    "The chosen account is no longer active.",
                    "Try removing the app again."
                )
            }
            val others = meta.slots.filter { it.id != safeKeep }

            val liveCeSt = fs.lstat(paths.liveCe(safePkg))
            val appCeSt = fs.lstat(paths.appDirCe(safePkg))
            val appDeSt = fs.lstat(paths.appDirDe(safePkg))
            val appExtSt = fs.lstat(paths.appDirExt(safePkg))
            if (liveCeSt.isSymlink || appCeSt.isSymlink || appDeSt.isSymlink || appExtSt.isSymlink) {
                return@withLock EngineResult.Err(
                    "Unsafe folder link",
                    "Detected a symlink in app vault folders.",
                    "Remove stopped to protect your data."
                )
            }
            for (slot in others) {
                if (fs.lstat(paths.slotCe(safePkg, slot.id)).isSymlink ||
                    fs.lstat(paths.slotDe(safePkg, slot.id)).isSymlink ||
                    fs.lstat(paths.slotExt(safePkg, slot.id)).isSymlink
                ) {
                    return@withLock EngineResult.Err(
                        "Unsafe folder link",
                        "Detected a symlink in parked slot ${slot.name}.",
                        "Remove stopped to protect your data."
                    )
                }
            }

            val now = clockMs()
            val appTrashId = trashManager.newTrashId(now)
            var trashedCount = 0

            val removeJournalRc = journalStore.write(
                JournalEntry(
                    opId = UUID.randomUUID().toString().replace("-", "").take(12),
                    operation = JournalOperation.REMOVE_APP,
                    packageName = safePkg,
                    fromSlotId = safeKeep,
                    phase = "JOURNALED",
                    wasEnabledBefore = false,
                    liveCeInodeBefore = liveCeSt.takeIf { it.isDir }?.toInode(),
                    targetCeInodeBefore = appCeSt.takeIf { it.isDir }?.toInode(),
                    targetDeInodeBefore = appDeSt.takeIf { it.isDir }?.toInode(),
                    targetExtInodeBefore = appExtSt.takeIf { it.isDir }?.toInode(),
                    trashId = appTrashId,
                    switchMode = SwitchEngineMode.RENAME,
                    startedAtMs = now
                )
            )
            if (removeJournalRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not save recovery record",
                    fs.errnoName(removeJournalRc),
                    "Remove stopped safely. No data was moved.",
                    removeJournalRc
                )
            }

            for (slot in others) {
                val slotTrashId = trashManager.deterministicTrashId(appTrashId, slot.id)
                val cePath = paths.slotCe(safePkg, slot.id)
                val dePath = paths.slotDe(safePkg, slot.id)
                val extPath = paths.slotExt(safePkg, slot.id)
                val sizeBytes = TreeOps.computeDirSize(fs, cePath) +
                    TreeOps.computeDirSize(fs, dePath) +
                    TreeOps.computeDirSize(fs, extPath)
                val hasCe = fs.lstat(cePath).isDir
                val hasDe = fs.lstat(dePath).isDir
                val hasExt = fs.lstat(extPath).isDir
                if (hasCe) {
                    val rc = trashManager.moveDirToTrash(cePath, "ce", slotTrashId, "data")
                    if (rc != FileSystem.ERR_OK) {
                        return@withLock EngineResult.Err(
                            "Remove paused safely",
                            "Could not move ${slot.name} to Trash: ${fs.errnoName(rc)}",
                            "Run Recovery in Settings → Diagnostics.",
                            rc
                        )
                    }
                }
                if (hasDe) {
                    val rc = trashManager.moveDirToTrash(dePath, "de", slotTrashId, "data")
                    if (rc != FileSystem.ERR_OK) {
                        return@withLock EngineResult.Err(
                            "Remove paused safely",
                            "Could not move ${slot.name} protected data to Trash: ${fs.errnoName(rc)}",
                            "Run Recovery in Settings → Diagnostics.",
                            rc
                        )
                    }
                }
                if (hasExt) {
                    val rc = trashManager.moveDirToTrash(extPath, "ext", slotTrashId, "data")
                    if (rc != FileSystem.ERR_OK) {
                        return@withLock EngineResult.Err(
                            "Remove paused safely",
                            "Could not move ${slot.name} external data to Trash: ${fs.errnoName(rc)}",
                            "Run Recovery in Settings → Diagnostics.",
                            rc
                        )
                    }
                }
                if (hasCe || hasDe || hasExt) {
                    val mRc = trashManager.writeTrashManifest(
                        TrashItem(
                            trashId = slotTrashId,
                            origin = TrashOrigin.REMOVED_APP,
                            packageName = safePkg,
                            slotId = slot.id,
                            displayName = slot.name,
                            hasCe = hasCe,
                            hasDe = hasDe,
                            hasExt = hasExt,
                            sizeBytes = sizeBytes,
                            createdAtMs = now,
                            expiresAtMs = now + TrashManager.RETENTION_MS
                        )
                    )
                    if (mRc != FileSystem.ERR_OK) {
                        return@withLock EngineResult.Err(
                            "Remove paused safely",
                            "Could not save Trash record: ${fs.errnoName(mRc)}",
                            "Run Recovery in Settings → Diagnostics.",
                            mRc
                        )
                    }
                    trashedCount++
                }
            }

            // Move the app vault metadata folders to Trash (so live app stays completely untouched).
            if (appCeSt.isDir) {
                val rc = trashManager.moveDirToTrash(paths.appDirCe(safePkg), "ce", appTrashId, "app_vault")
                if (rc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err(
                        "Remove paused safely",
                        "Could not move app vault to Trash: ${fs.errnoName(rc)}",
                        "Run Recovery in Settings → Diagnostics.",
                        rc
                    )
                }
            }
            if (appDeSt.isDir) {
                val rc = trashManager.moveDirToTrash(paths.appDirDe(safePkg), "de", appTrashId, "app_vault")
                if (rc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err(
                        "Remove paused safely",
                        "Could not move protected app vault to Trash: ${fs.errnoName(rc)}",
                        "Run Recovery in Settings → Diagnostics.",
                        rc
                    )
                }
            }
            if (appExtSt.isDir) {
                val rc = trashManager.moveDirToTrash(paths.appDirExt(safePkg), "ext", appTrashId, "app_vault")
                if (rc != FileSystem.ERR_OK) {
                    return@withLock EngineResult.Err(
                        "Remove paused safely",
                        "Could not move external app vault to Trash: ${fs.errnoName(rc)}",
                        "Run Recovery in Settings → Diagnostics.",
                        rc
                    )
                }
            }

            val clearRc = journalStore.clear()
            if (clearRc != FileSystem.ERR_OK) {
                return@withLock EngineResult.Err(
                    "Could not clear recovery record",
                    fs.errnoName(clearRc),
                    "App removed; run Recovery in Diagnostics to finish cleanup.",
                    clearRc
                )
            }
            EngineResult.Ok(trashedCount)
        }
    }

    /**
     * Guarded Trash restore: enforces globalLock, probeGate, and recovery guard.
     */
    suspend fun restoreTrashItem(item: TrashItem): EngineResult<AccountSlot> = globalLock.withLock {
        val gate = probeGateProvider()
        gate.blockReason()?.let { reason ->
            return@withLock EngineResult.Err("Restore blocked", reason, "Run the compatibility check first.")
        }
        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard
        trashManager.restoreDeletedSlot(item, metadataStore)
    }

    /**
     * Guarded permanent Trash delete: enforces globalLock, probeGate, and recovery guard.
     */
    suspend fun deleteTrashForever(trashId: String): EngineResult<Unit> = globalLock.withLock {
        val safeId = runCatching { Validators.validateTrashId(trashId) }
            .getOrElse { return@withLock EngineResult.Err("Invalid Trash item", it.message.orEmpty(), "Refresh Trash.") }
        val gate = probeGateProvider()
        gate.blockReason()?.let { reason ->
            return@withLock EngineResult.Err("Delete blocked", reason, "Run the compatibility check first.")
        }
        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard
        val rc = trashManager.deleteForever(safeId)
        if (rc != FileSystem.ERR_OK) {
            return@withLock EngineResult.Err("Delete failed", fs.errnoName(rc), "Try again.", rc)
        }
        EngineResult.Ok(Unit)
    }

    /**
     * Guarded Trash empty: enforces globalLock, probeGate, and recovery guard.
     */
    suspend fun emptyTrash(): EngineResult<Int> = globalLock.withLock {
        val gate = probeGateProvider()
        gate.blockReason()?.let { reason ->
            return@withLock EngineResult.Err("Empty Trash blocked", reason, "Run the compatibility check first.")
        }
        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard
        EngineResult.Ok(trashManager.emptyAll())
    }

    /**
     * Quietly purges expired 7-day Trash items ONLY when probeGate passes and no recovery is needed.
     */
    suspend fun purgeExpiredTrashIfSafe(): EngineResult<Int> = globalLock.withLock {
        val gate = probeGateProvider()
        gate.blockReason()?.let { reason ->
            return@withLock EngineResult.Err("Trash purge skipped", reason, "Run the compatibility check first.")
        }
        val guard = recoveryEngine.ensureSafeToProceed()
        if (guard is EngineResult.Err) return@withLock guard
        EngineResult.Ok(trashManager.purgeExpired(clockMs()))
    }

    /**
     * Swaps one directory scope (`ce`, `de`, or `ext`).
     * Never copies. Never overwrites. Uses `RENAME_EXCHANGE` when both exist & supported.
     */
    private fun performScopeSwap(
        live: String,
        parkedFrom: String,
        parkedTo: String,
        allowExchange: Boolean,
        uid: Int,
        ctx: String,
        onParked: () -> Int,
        onActivated: () -> Int
    ): Result<Unit> {
        val liveExists = fs.lstat(live).exists
        val targetExists = fs.lstat(parkedTo).exists

        if (liveExists && targetExists) {
            if (allowExchange) {
                val exRc = fs.renameAt2(live, parkedTo, FileSystem.RENAME_EXCHANGE)
                if (exRc == FileSystem.ERR_OK) {
                    // After exchange: `live` now holds target's old data; `parkedTo` now holds from's old data.
                    crashHook("SWITCH_EXCHANGED_BEFORE_PARK")
                    // Move `parkedTo` (now holding from's old data) to `parkedFrom` via RENAME_NOREPLACE.
                    val mvRc = moveNoReplace(parkedTo, parkedFrom)
                    if (mvRc != FileSystem.ERR_OK) {
                        // Undo exchange immediately if safe!
                        fs.renameAt2(live, parkedTo, FileSystem.RENAME_EXCHANGE)
                        return Result.failure(ErrnoException(mvRc, fs.errnoName(mvRc)))
                    }
                    fsyncParentOf(live); fsyncParentOf(parkedFrom)
                    val pRc = onParked()
                    if (pRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(pRc, fs.errnoName(pRc)))
                    val aRc = onActivated()
                    if (aRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(aRc, fs.errnoName(aRc)))
                    return Result.success(Unit)
                }
                if (exRc != FileSystem.ERR_ENOSYS && exRc != FileSystem.ERR_EINVAL) {
                    // Real filesystem error (e.g. EXDEV) — DO NOT fallback!
                    return Result.failure(ErrnoException(exRc, fs.errnoName(exRc)))
                }
            }
            // Journaled two-rename path (no RENAME_EXCHANGE kernel support).
            val parkRc = moveNoReplace(live, parkedFrom)
            if (parkRc != FileSystem.ERR_OK) {
                return Result.failure(ErrnoException(parkRc, fs.errnoName(parkRc)))
            }
            fsyncParentOf(parkedFrom)
            val pRc = onParked()
            if (pRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(pRc, fs.errnoName(pRc)))
            crashHook("SWITCH_TWO_RENAME_AFTER_PARK")

            val actRc = moveNoReplace(parkedTo, live)
            if (actRc != FileSystem.ERR_OK) {
                return Result.failure(ErrnoException(actRc, fs.errnoName(actRc)))
            }
            fsyncParentOf(live)
            val aRc = onActivated()
            if (aRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(aRc, fs.errnoName(aRc)))
            return Result.success(Unit)
        }

        if (liveExists && !targetExists) {
            // Park current live data, then create a fresh empty live directory.
            val parkRc = moveNoReplace(live, parkedFrom)
            if (parkRc != FileSystem.ERR_OK) {
                return Result.failure(ErrnoException(parkRc, fs.errnoName(parkRc)))
            }
            fsyncParentOf(parkedFrom)
            val pRc = onParked()
            if (pRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(pRc, fs.errnoName(pRc)))

            val mkRc = fs.mkdirSingle(live, 0b111_000_000)
            if (mkRc != FileSystem.ERR_OK) {
                return Result.failure(ErrnoException(mkRc, fs.errnoName(mkRc)))
            }
            if (uid > 10000) fs.lchownNoFollow(live, uid, uid)
            if (ctx.isNotBlank()) fs.lsetSelinuxContext(live, ctx)
            fsyncParentOf(live)
            val aRc = onActivated()
            if (aRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(aRc, fs.errnoName(aRc)))
            return Result.success(Unit)
        }

        if (!liveExists && targetExists) {
            // Live was missing (e.g. quarantined empty folder) — activate parked target directly.
            val pRc = onParked()
            if (pRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(pRc, fs.errnoName(pRc)))
            val actRc = moveNoReplace(parkedTo, live)
            if (actRc != FileSystem.ERR_OK) {
                return Result.failure(ErrnoException(actRc, fs.errnoName(actRc)))
            }
            fsyncParentOf(live)
            val aRc = onActivated()
            if (aRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(aRc, fs.errnoName(aRc)))
            return Result.success(Unit)
        }

        // Neither exists: create fresh empty live folder.
        val mkRc = fs.mkdirSingle(live, 0b111_000_000)
        if (mkRc == FileSystem.ERR_OK && uid > 10000) {
            fs.lchownNoFollow(live, uid, uid)
            if (ctx.isNotBlank()) fs.lsetSelinuxContext(live, ctx)
            fsyncParentOf(live)
        }
        val pRc = onParked()
        if (pRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(pRc, fs.errnoName(pRc)))
        val aRc = onActivated()
        if (aRc != FileSystem.ERR_OK) return Result.failure(JournalWriteException(aRc, fs.errnoName(aRc)))
        return Result.success(Unit)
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

    private fun elapsedMs(startedNs: Long): Long =
        ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)

    private fun fail(
        onStage: (SwitchStage) -> Unit,
        title: String,
        detail: String,
        nextStep: String,
        errno: Int = 0
    ): EngineResult.Err {
        onStage(SwitchStage.FAILED)
        return EngineResult.Err(title, detail, nextStep, errno)
    }

    private open class ErrnoException(val errno: Int, message: String) : RuntimeException(message)
    private class JournalWriteException(errno: Int, message: String) : ErrnoException(errno, message)
}
