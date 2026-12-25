package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppThemeMode
import com.example.data.SizeCacheStore
import com.example.data.SpacePreferences
import com.example.data.SpacePreferencesRepository
import com.example.data.TwinSpaceEngineProvider
import com.example.data.VaultEngineBundle
import com.example.domain.AccountSlot
import com.example.domain.AppLockGuard
import com.example.domain.EngineResult
import com.example.domain.InstalledAppSummary
import com.example.domain.ManagedAppRecord
import com.example.domain.PendingShortcut
import com.example.domain.ProbeGateState
import com.example.domain.SwitchEngineMode
import com.example.domain.SwitchStage
import com.example.domain.TrashItem
import com.example.domain.TreeOps
import com.example.domain.Validators
import com.example.domain.VaultProgress
import com.example.root.AdvancedAppTools
import com.example.root.CompatibilityProbe
import com.example.root.CompatibilityProbeReport
import com.example.root.DiagnosticLogEntry
import com.example.root.RebootPersistenceState
import com.example.root.RebootVerifyReport
import com.example.root.RootClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class SwitchProgressUi(
    val packageName: String,
    val targetSlotId: String,
    val stage: SwitchStage
)

data class AppErrorUi(
    val title: String,
    val detail: String,
    val nextStep: String,
    val diagnosticReport: String? = null
)

data class RecoveryNeededUi(
    val title: String,
    val summary: String,
    val diagnosticReport: String
)

sealed class UiEvent {
    data class Message(val text: String) : UiEvent()
    data class UndoTrash(val text: String, val item: TrashItem) : UiEvent()
    data class Error(val error: AppErrorUi) : UiEvent()
    data object ConfirmHaptic : UiEvent()
    data object RejectHaptic : UiEvent()
}

data class AppPrivacyUi(
    val packageName: String,
    val isNetBlocked: Boolean = false,
    val isNotifMuted: Boolean = false,
    val isBgRestricted: Boolean = false,
    val isClipboardBlocked: Boolean = false
)

data class TwinSpaceUiState(
    val isInitializing: Boolean = true,
    val preferencesLoaded: Boolean = false,
    val isRefreshing: Boolean = false,
    val rootGranted: Boolean = false,
    val rootProvider: String = "",
    val legacyComExampleInstalled: Boolean = false,
    val probeGate: ProbeGateState = ProbeGateState(),
    val probeReport: CompatibilityProbeReport? = null,
    val rebootState: RebootPersistenceState? = null,
    val rebootVerifyReport: RebootVerifyReport? = null,
    val isProbing: Boolean = false,
    val recoveryBanner: String? = null,
    val recoveryNeeded: RecoveryNeededUi? = null,
    val managedApps: List<ManagedAppRecord> = emptyList(),
    val installedApps: List<InstalledAppSummary> = emptyList(),
    val isLoadingInstalledApps: Boolean = true,
    val sizeCache: Map<String, Long> = emptyMap(),
    val trashItems: List<TrashItem> = emptyList(),
    val trashTotalBytes: Long = 0L,
    val rootServiceError: String? = null,
    val switchProgress: SwitchProgressUi? = null,
    val verifiedPulseKey: String? = null,
    val activeTaskProgress: VaultProgress? = null,
    val isTaskCancellable: Boolean = false,
    val privacyMap: Map<String, AppPrivacyUi> = emptyMap(),
    val preferences: SpacePreferences = SpacePreferences(),
    val diagnosticLogs: List<DiagnosticLogEntry> = emptyList(),
    val lockedByBiometric: Boolean = false,
    val authUnavailableReason: String? = null,
    val pendingError: AppErrorUi? = null
)

class TwinSpaceViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val prefsRepo = SpacePreferencesRepository(appContext)
    private val sizeCacheStore = SizeCacheStore(appContext)
    private val iconCache = LruCache<String, Bitmap>(160)
    private val pendingIconUpdates = ConcurrentHashMap<String, Bitmap>()
    private val inFlightIconKeys: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val iconFlushScheduled = AtomicBoolean(false)
    private val installedAppsLoading = AtomicBoolean(false)
    private val lockGuard = AppLockGuard()

    private val _appIcons = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val appIcons: StateFlow<Map<String, Bitmap>> = _appIcons.asStateFlow()

    private val _uiState = MutableStateFlow(TwinSpaceUiState())
    val uiState: StateFlow<TwinSpaceUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val taskCancelFlag = AtomicBoolean(false)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { prefsRepo.applyInitialAmoledDetectionIfNeeded() }
        }
        viewModelScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                val allowedShortcut = synchronized(lockGuard) {
                    lockGuard.onPreferencesLoaded(prefs.biometricLockEnabled)
                }
                _uiState.update { state ->
                    state.copy(
                        preferences = prefs,
                        preferencesLoaded = true,
                        lockedByBiometric = lockGuard.isLocked,
                        authUnavailableReason = lockGuard.authUnavailableReason
                    )
                }
                allowedShortcut?.let { runShortcut(it) }
            }
        }
        viewModelScope.launch {
            AdvancedAppTools.logs.collect { logs ->
                _uiState.update { it.copy(diagnosticLogs = logs) }
            }
        }
        bootstrap()
    }

    fun unlockBiometric() {
        val allowedShortcut = synchronized(lockGuard) {
            lockGuard.onUnlocked()
        }
        _uiState.update {
            it.copy(
                lockedByBiometric = false,
                authUnavailableReason = null
            )
        }
        allowedShortcut?.let { runShortcut(it) }
    }

    fun onAuthUnavailable(reason: String) {
        synchronized(lockGuard) {
            lockGuard.onAuthUnavailable(reason)
        }
        _uiState.update {
            it.copy(
                lockedByBiometric = lockGuard.isLocked,
                authUnavailableReason = lockGuard.authUnavailableReason
            )
        }
    }

    fun onAppBackgrounded() {
        synchronized(lockGuard) {
            lockGuard.onBackgrounded()
        }
        _uiState.update {
            it.copy(
                lockedByBiometric = lockGuard.isLocked,
                authUnavailableReason = lockGuard.authUnavailableReason
            )
        }
    }

    private val homeCache by lazy { com.example.data.HomeCacheStore(appContext) }

    /** Taps made while startup checks run wait here instead of racing recovery. */
    private suspend fun awaitStartup() {
        _uiState.first { !it.isInitializing }
    }

    fun bootstrap() {
        viewModelScope.launch {
            _uiState.update { it.copy(isInitializing = true) }
            try {
                // Draw the last known list at once; checks continue behind it.
                val cachedApps = withContext(Dispatchers.IO) { homeCache.load() }
                if (cachedApps.isNotEmpty()) {
                    _uiState.update { if (it.managedApps.isEmpty()) it.copy(managedApps = cachedApps) else it }
                    withContext(Dispatchers.IO) {
                        cachedApps.forEach { app ->
                            loadIconBitmap(app.packageName)?.let { bmp -> enqueueIconPublish(app.packageName, bmp) }
                        }
                    }
                }
                val (gate, reboot, legacy, cachedSizes) = withContext(Dispatchers.IO) {
                    val g = CompatibilityProbe.loadProbeGate(appContext)
                    val r = CompatibilityProbe.loadRebootState(appContext)
                    val l = TwinSpaceEngineProvider.isLegacyComExampleInstalled(appContext)
                    val s = sizeCacheStore.loadAll()
                    arrayOf(g, r, l, s)
                }
                @Suppress("UNCHECKED_CAST")
                _uiState.update {
                    it.copy(
                        probeGate = gate as ProbeGateState,
                        rebootState = reboot as RebootPersistenceState?,
                        legacyComExampleInstalled = legacy as Boolean,
                        sizeCache = cachedSizes as Map<String, Long>
                    )
                }
                val rootOk = withContext(Dispatchers.IO) { AdvancedAppTools.isRootAvailable() }
                val provider = if (rootOk) withContext(Dispatchers.IO) { RootClient.detectProviderViaLibsu() } else ""
                _uiState.update {
                    it.copy(
                        rootGranted = rootOk,
                        rootProvider = provider,
                        managedApps = if (rootOk) it.managedApps else emptyList()
                    )
                }

                if (rootOk) {
                    val bundle = TwinSpaceEngineProvider.acquire(appContext)
                    if (bundle != null) {
                        _uiState.update { it.copy(rootServiceError = null) }
                        val rec = withContext(Dispatchers.IO) { bundle.switchMachine.recover() }
                        if (rec is EngineResult.Ok) {
                            updateRecoveryState(rec.value)
                        }
                        reconcileAndTrackReverted(bundle)
                        refreshAllInternal(bundle, refreshSizesInBackground = true)
                    } else {
                        _uiState.update {
                            it.copy(rootServiceError = "Root helper did not connect yet. Tap Retry to reload your apps.")
                        }
                    }
                }
                // Warm installed app list in the background so Home renders immediately without waiting.
                viewModelScope.launch(Dispatchers.IO) { loadInstalledAppsInternal() }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AdvancedAppTools.record(
                    "Startup",
                    false,
                    t.message ?: t::class.simpleName.orEmpty()
                )
                _uiState.update {
                    it.copy(rootServiceError = t.message ?: "Could not load vault data.")
                }
            } finally {
                _uiState.update { it.copy(isInitializing = false) }
            }
        }
    }

    fun requestRootAccess() {
        viewModelScope.launch {
            val res = AdvancedAppTools.requestRoot()
            if (res.isSuccess) {
                val provider = res.getOrDefault("Root")
                _uiState.update { it.copy(rootGranted = true, rootProvider = provider) }
                _events.emit(UiEvent.ConfirmHaptic)
                try {
                    val bundle = TwinSpaceEngineProvider.acquire(appContext)
                    if (bundle != null) {
                        val rec = withContext(Dispatchers.IO) { bundle.switchMachine.recover() }
                        if (rec is EngineResult.Ok) {
                            updateRecoveryState(rec.value)
                        }
                        reconcileAndTrackReverted(bundle)
                        refreshAllInternal(bundle, refreshSizesInBackground = true)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    AdvancedAppTools.record("Root init", false, t.message ?: t::class.simpleName.orEmpty())
                }
                _events.emit(UiEvent.Message("Root access granted"))
            } else {
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(
                    UiEvent.Error(
                        AppErrorUi(
                            title = "Root access denied",
                            detail = res.exceptionOrNull()?.message ?: "Allow HollowSpace in your root manager.",
                            nextStep = "Open Magisk, KernelSU, or APatch and grant root access."
                        )
                    )
                )
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    probeGate = CompatibilityProbe.loadProbeGate(appContext),
                    rebootState = CompatibilityProbe.loadRebootState(appContext),
                    legacyComExampleInstalled = TwinSpaceEngineProvider.isLegacyComExampleInstalled(appContext)
                )
            }
            try {
                val bundle = TwinSpaceEngineProvider.acquire(appContext)
                if (bundle != null) {
                    _uiState.update { it.copy(rootServiceError = null) }
                    reconcileAndTrackReverted(bundle)
                    refreshAllInternal(bundle, refreshSizesInBackground = true)
                } else if (_uiState.value.rootGranted) {
                    _uiState.update {
                        it.copy(rootServiceError = "Root helper did not connect. Tap Retry to reload your apps.")
                    }
                }
                viewModelScope.launch(Dispatchers.IO) { loadInstalledAppsInternal() }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AdvancedAppTools.record("Refresh", false, t.message ?: t::class.simpleName.orEmpty())
            } finally {
                _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    private suspend fun refreshAllInternal(
        bundle: VaultEngineBundle,
        refreshSizesInBackground: Boolean
    ) = withContext(Dispatchers.IO) {
        val pkgs = bundle.metadataStore.listManagedPackages()
        val pkgStates = AdvancedAppTools.queryPackageStates()
        val disabled = pkgStates.disabled
        val running = pkgStates.running
        val blockedUids = pkgStates.blockedUids
        val cachedSizes = _uiState.value.sizeCache

        val records = pkgs.mapNotNull { pkg ->
            val meta = bundle.metadataStore.readOrRebuild(pkg) ?: return@mapNotNull null
            val pkgInfo = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
            val appInfo = pkgInfo?.applicationInfo
            val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() } ?: pkg
            val uid = appInfo?.uid ?: -1
            val slotsWithCachedSize = meta.slots.map { slot ->
                val cached = cachedSizes[SizeCacheStore.key(pkg, slot.id)] ?: slot.cachedSizeBytes
                slot.copy(
                    isActive = slot.id == meta.activeSlotId,
                    cachedSizeBytes = cached
                )
            }
            ManagedAppRecord(
                packageName = pkg,
                label = label,
                versionName = pkgInfo?.versionName.orEmpty(),
                uid = uid,
                activeSlotId = meta.activeSlotId,
                slots = slotsWithCachedSize,
                includeExternalByDefault = meta.includeExternalByDefault,
                isFrozen = pkg in disabled,
                isRunning = pkg in running,
                isNetBlocked = uid > 10000 && uid in blockedUids,
                switchMode = meta.switchMode
            )
        }.sortedBy { it.label.lowercase() }

        // Ensure icons for managed apps are cached and published via the dedicated icon flow.
        records.forEach { app ->
            loadIconBitmap(app.packageName)?.let { bmp -> enqueueIconPublish(app.packageName, bmp) }
        }

        _uiState.update { state ->
            state.copy(
                managedApps = records,
                probeGate = CompatibilityProbe.loadProbeGate(appContext)
            )
        }

        homeCache.save(records)

        // Purge expired 7-day Trash items ONLY when probe gate passes and no recovery is needed.
        bundle.switchMachine.purgeExpiredTrashIfSafe()
        val trashItems = bundle.trashManager.listItems()
        val trashBytes = trashItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }

        _uiState.update { it.copy(trashItems = trashItems, trashTotalBytes = trashBytes) }

        if (refreshSizesInBackground && records.isNotEmpty()) {
            refreshSizesAsync(bundle, records)
        }
    }

    private fun refreshSizesAsync(bundle: VaultEngineBundle, records: List<ManagedAppRecord>) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _uiState.value.sizeCache.toMutableMap()
            for (app in records) {
                for (slot in app.slots) {
                    if (app.switchMode == SwitchEngineMode.BIND_MOUNT && slot.id == "main" && app.activeSlotId != "main") {
                        continue
                    }
                    val isActive = slot.id == app.activeSlotId
                    val cePath = when (app.switchMode) {
                        SwitchEngineMode.BIND_MOUNT ->
                            if (slot.id == "main") bundle.paths.liveCe(app.packageName) else bundle.paths.bindSlotCe(app.packageName, slot.id)
                        SwitchEngineMode.RENAME ->
                            if (isActive) bundle.paths.liveCe(app.packageName) else bundle.paths.slotCe(app.packageName, slot.id)
                    }
                    val dePath = when (app.switchMode) {
                        SwitchEngineMode.BIND_MOUNT ->
                            if (slot.id == "main") bundle.paths.liveDe(app.packageName) else bundle.paths.bindSlotDe(app.packageName, slot.id)
                        SwitchEngineMode.RENAME ->
                            if (isActive) bundle.paths.liveDe(app.packageName) else bundle.paths.slotDe(app.packageName, slot.id)
                    }
                    val total = TreeOps.computeDirSize(bundle.fs, cePath) + TreeOps.computeDirSize(bundle.fs, dePath)
                    updated[SizeCacheStore.key(app.packageName, slot.id)] = total
                }
            }
            sizeCacheStore.saveAll(updated)
            _uiState.update { state ->
                state.copy(
                    sizeCache = updated,
                    managedApps = state.managedApps.map { app ->
                        app.copy(
                            slots = app.slots.map { s ->
                                s.copy(cachedSizeBytes = updated[SizeCacheStore.key(app.packageName, s.id)] ?: s.cachedSizeBytes)
                            }
                        )
                    }
                )
            }
        }
    }

    private suspend fun loadInstalledAppsInternal() = withContext(Dispatchers.IO) {
        if (!installedAppsLoading.compareAndSet(false, true)) return@withContext
        try {
            val showSys = _uiState.value.preferences.showSystemApps
            val managedCounts = _uiState.value.managedApps.associate { it.packageName to it.slots.size }
            // Single IPC call for all launchable packages instead of calling getLaunchIntentForPackage() per app.
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchablePkgs = runCatching {
                pm.queryIntentActivities(launcherIntent, 0)
                    .mapNotNullTo(HashSet()) { it.activityInfo?.packageName }
            }.getOrDefault(emptySet())

            val list = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
                .filter { info ->
                    if (info.packageName == appContext.packageName) return@filter false
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    if (!showSys && isSys) return@filter false
                    info.packageName in launchablePkgs || info.packageName in managedCounts
                }
                .map { info ->
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
                    InstalledAppSummary(
                        packageName = info.packageName,
                        label = label,
                        versionName = "",
                        isSystem = isSys,
                        managedAccountCount = managedCounts[info.packageName] ?: 0
                    )
                }
                .sortedBy { it.label.lowercase() }

            _uiState.update { it.copy(installedApps = list, isLoadingInstalledApps = false) }
        } finally {
            installedAppsLoading.set(false)
        }
    }

    fun requestIcon(packageName: String) {
        val cached = iconCache.get(packageName)
        if (cached != null) {
            if (packageName !in _appIcons.value) {
                enqueueIconPublish(packageName, cached)
            }
            return
        }
        if (!inFlightIconKeys.add(packageName)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bmp = loadIconBitmap(packageName) ?: return@launch
                enqueueIconPublish(packageName, bmp)
            } finally {
                inFlightIconKeys.remove(packageName)
            }
        }
    }

    private fun enqueueIconPublish(packageName: String, bmp: Bitmap) {
        pendingIconUpdates[packageName] = bmp
        if (iconFlushScheduled.compareAndSet(false, true)) {
            viewModelScope.launch(Dispatchers.IO) {
                delay(45L)
                iconFlushScheduled.set(false)
                if (pendingIconUpdates.isEmpty()) return@launch
                val batch = HashMap<String, Bitmap>(pendingIconUpdates.size)
                val it = pendingIconUpdates.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    batch[entry.key] = entry.value
                    it.remove()
                }
                if (batch.isNotEmpty()) {
                    _appIcons.update { current -> current + batch }
                }
            }
        }
    }

    private fun loadIconBitmap(packageName: String): Bitmap? {
        iconCache.get(packageName)?.let { return it }
        return runCatching {
            val d = pm.getApplicationIcon(packageName)
            val bmp = d.toBitmap(96, 96, Bitmap.Config.ARGB_8888)
            iconCache.put(packageName, bmp)
            bmp
        }.getOrNull()
    }

    // ---- Compatibility Probe ----

    fun runCompatibilityProbe() {
        viewModelScope.launch {
            _uiState.update { it.copy(isProbing = true) }
            val serviceRes = RootClient.getService(appContext)
            if (serviceRes.isFailure) {
                _uiState.update { it.copy(isProbing = false) }
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(
                    UiEvent.Error(
                        AppErrorUi(
                            title = "Could not start root helper",
                            detail = serviceRes.exceptionOrNull()?.message ?: "RootService failed to bind.",
                            nextStep = "Check that root access is granted in your root manager."
                        )
                    )
                )
                return@launch
            }
            try {
                val service = serviceRes.getOrThrow()
                val provider = RootClient.detectProviderViaLibsu()
                val report = CompatibilityProbe.runFullProbe(appContext, service, provider)
                val gate = CompatibilityProbe.loadProbeGate(appContext)
                AdvancedAppTools.record(
                    "Compatibility probe",
                    report.allPairsPassed,
                    "bind=${gate.bindMountPassed} ce=${gate.cePassed} de=${gate.dePassed} ext=${gate.extPassed}"
                )
                _uiState.update {
                    it.copy(
                        isProbing = false,
                        rootGranted = true,
                        rootProvider = provider,
                        probeReport = report,
                        probeGate = gate
                    )
                }
                _events.emit(if (report.allPairsPassed) UiEvent.ConfirmHaptic else UiEvent.RejectHaptic)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update { it.copy(isProbing = false) }
                AdvancedAppTools.record("Compatibility probe", false, t.message ?: t::class.simpleName.orEmpty())
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(
                    UiEvent.Error(
                        AppErrorUi(
                            title = "Compatibility probe failed",
                            detail = t.message ?: t::class.simpleName ?: "Unexpected root helper error.",
                            nextStep = "Ensure root access is granted and try running the probe again."
                        )
                    )
                )
            }
        }
    }

    fun prepareRebootProbe() {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val service = RootClient.getService(appContext).getOrNull() ?: return@withContext null
                CompatibilityProbe.prepareRebootCheck(appContext, service)
            } ?: return@launch
            if (res.isSuccess) {
                _uiState.update { it.copy(rebootState = res.getOrNull()) }
                _events.emit(UiEvent.Message("Test files placed. Restart your phone, then tap Verify."))
            } else {
                _events.emit(
                    UiEvent.Error(
                        AppErrorUi("Prepare failed", res.exceptionOrNull()?.message.orEmpty(), "Check root access.")
                    )
                )
            }
        }
    }

    fun verifyRebootProbe() {
        viewModelScope.launch {
            val pair = withContext(Dispatchers.IO) {
                val service = RootClient.getService(appContext).getOrNull() ?: return@withContext null
                val res = CompatibilityProbe.verifyRebootCheck(appContext, service)
                val gate = if (res.isSuccess) CompatibilityProbe.loadProbeGate(appContext) else null
                res to gate
            } ?: return@launch
            val (res, gate) = pair
            if (res.isSuccess && gate != null) {
                val report = res.getOrNull()
                _uiState.update { it.copy(rebootVerifyReport = report, probeGate = gate) }
                if (report?.didReboot == true && gate.canMutateAccounts) {
                    _events.emit(UiEvent.ConfirmHaptic)
                    _events.emit(UiEvent.Message("Reboot check passed. Account switching is now unlocked."))
                } else if (report?.didReboot == false) {
                    _events.emit(UiEvent.Message("Phone has not restarted yet. Reboot first, then tap Verify."))
                } else {
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Message("Reboot check failed. Switching stays blocked."))
                }
            } else {
                _events.emit(UiEvent.Message(res.exceptionOrNull()?.message ?: "Verify failed"))
            }
        }
    }

    fun cleanupRebootProbe() {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val service = RootClient.getService(appContext).getOrNull() ?: return@withContext null
                CompatibilityProbe.cleanupRebootCheck(appContext, service)
            } ?: return@launch
            _uiState.update { it.copy(rebootState = null, rebootVerifyReport = null) }
            _events.emit(UiEvent.Message(res.getOrElse { it.message ?: "Cleanup finished" }))
        }
    }

    // ---- Vault Operations ----

    fun enrollApp(packageName: String, onDone: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: run {
                onDone?.invoke(false)
                return@launch
            }
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.enrollApp(
                    packageName = packageName,
                    includeExternalDefault = _uiState.value.preferences.isolateExternalByDefault
                )
            }
            handleEngineResult(res, successMsg = "Added app. Current login saved as Main.") {
                refreshAllInternal(bundle, refreshSizesInBackground = true)
                loadInstalledAppsInternal()
                onDone?.invoke(true)
            }
            if (res is EngineResult.Err) onDone?.invoke(false)
        }
    }

    fun createFreshAccount(
        packageName: String,
        name: String,
        colorKey: String,
        includeExternal: Boolean
    ) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.createFreshAccount(packageName, name, colorKey, includeExternal)
            }
            handleEngineResult(res, successMsg = "Created fresh account") {
                refreshAllInternal(bundle, refreshSizesInBackground = false)
            }
        }
    }

    fun updateAccountAppearance(packageName: String, slotId: String, name: String, colorKey: String) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.updateAccountAppearance(packageName, slotId, name, colorKey)
            }
            handleEngineResult(res, successMsg = "Account updated") {
                refreshAllInternal(bundle, refreshSizesInBackground = false)
            }
        }
    }

    fun switchAccount(packageName: String, targetSlotId: String, launchOverride: Boolean? = null) {
        if (_uiState.value.switchProgress != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(switchProgress = SwitchProgressUi(packageName, targetSlotId, SwitchStage.PREFLIGHT))
            }
            awaitStartup()
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: run {
                _uiState.update { it.copy(switchProgress = null) }
                return@launch
            }
            val launch = launchOverride ?: _uiState.value.preferences.autoLaunchOnSwitch
            _uiState.update {
                it.copy(switchProgress = SwitchProgressUi(packageName, targetSlotId, SwitchStage.PREFLIGHT))
            }
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.switchAccount(
                    packageName = packageName,
                    targetSlotId = targetSlotId,
                    launchAfter = launch,
                    onStage = { stage ->
                        _uiState.update {
                            it.copy(switchProgress = SwitchProgressUi(packageName, targetSlotId, stage))
                        }
                    }
                )
            }
            _uiState.update { it.copy(switchProgress = null) }
            when (res) {
                is EngineResult.Ok -> {
                    prefsRepo.setLastSwitchDurationMs(res.durationMs)
                    prefsRepo.clearRevertedToMainPackage(packageName)
                    AdvancedAppTools.record("Switch account", true, "duration=${res.durationMs}ms")
                    val pulseKey = "$packageName::$targetSlotId"
                    _uiState.update { it.copy(verifiedPulseKey = pulseKey) }
                    _events.emit(UiEvent.ConfirmHaptic)
                    res.warning?.let { _events.emit(UiEvent.Message(it)) }
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(450L)
                        _uiState.update { state ->
                            if (state.verifiedPulseKey == pulseKey) state.copy(verifiedPulseKey = null) else state
                        }
                    }
                    refreshAllInternal(bundle, refreshSizesInBackground = false)
                }
                is EngineResult.Err -> {
                    AdvancedAppTools.record("Switch account", false, "errno=${res.errno}")
                    recordRecoveryErrorIfNeeded(res)
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Error(AppErrorUi(res.title, res.detail, res.nextStep, res.diagnosticReport)))
                }
            }
        }
    }

    fun launchManagedApp(packageName: String) {
        viewModelScope.launch {
            val app = _uiState.value.managedApps.firstOrNull { it.packageName == packageName }
            if (app?.isFrozen == true) {
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(UiEvent.Message("${app.label} is frozen. Unfreeze it in Manage first."))
                return@launch
            }
            val launchIntent = runCatching {
                pm.getLaunchIntentForPackage(packageName)
            }.getOrNull()
            if (launchIntent == null) {
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(UiEvent.Message("Could not find a launchable screen for this app."))
                return@launch
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching { appContext.startActivity(launchIntent) }.isSuccess
            if (started) {
                _events.emit(UiEvent.ConfirmHaptic)
            } else {
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(UiEvent.Message("Could not open app."))
            }
        }
    }

    fun returnToMain(packageName: String) {
        if (_uiState.value.switchProgress != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(switchProgress = SwitchProgressUi(packageName, "main", SwitchStage.PREFLIGHT))
            }
            awaitStartup()
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: run {
                _uiState.update { it.copy(switchProgress = null) }
                return@launch
            }
            _uiState.update {
                it.copy(switchProgress = SwitchProgressUi(packageName, "main", SwitchStage.PREFLIGHT))
            }
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.returnToMain(
                    packageName = packageName,
                    onStage = { stage ->
                        _uiState.update {
                            it.copy(switchProgress = SwitchProgressUi(packageName, "main", stage))
                        }
                    }
                )
            }
            _uiState.update { it.copy(switchProgress = null) }
            when (res) {
                is EngineResult.Ok -> {
                    prefsRepo.setLastSwitchDurationMs(res.durationMs)
                    prefsRepo.clearRevertedToMainPackage(packageName)
                    AdvancedAppTools.record("Return to Main", true, "duration=${res.durationMs}ms")
                    val pulseKey = "$packageName::main"
                    _uiState.update { it.copy(verifiedPulseKey = pulseKey) }
                    _events.emit(UiEvent.ConfirmHaptic)
                    _events.emit(UiEvent.Message("Returned to Main"))
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(450L)
                        _uiState.update { state ->
                            if (state.verifiedPulseKey == pulseKey) state.copy(verifiedPulseKey = null) else state
                        }
                    }
                    refreshAllInternal(bundle, refreshSizesInBackground = false)
                }
                is EngineResult.Err -> {
                    AdvancedAppTools.record("Return to Main", false, "errno=${res.errno}")
                    recordRecoveryErrorIfNeeded(res)
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Error(AppErrorUi(res.title, res.detail, res.nextStep, res.diagnosticReport)))
                }
            }
        }
    }

    fun handleShortcutIntent(intent: Intent?) {
        val pkg = intent?.getStringExtra(com.example.data.ShortcutHelper.EXTRA_SWITCH_PACKAGE) ?: return
        val slotId = intent.getStringExtra(com.example.data.ShortcutHelper.EXTRA_SWITCH_SLOT) ?: return
        val allowed = synchronized(lockGuard) {
            lockGuard.onShortcutIntent(pkg, slotId)
        }
        if (allowed != null) {
            runShortcut(allowed)
        }
    }

    private fun runShortcut(req: PendingShortcut) {
        switchAccount(req.packageName, req.slotId, launchOverride = true)
    }

    fun duplicateAccount(
        packageName: String,
        sourceSlotId: String,
        newName: String,
        colorKey: String,
        includeExternal: Boolean
    ) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            taskCancelFlag.set(false)
            _uiState.update {
                it.copy(activeTaskProgress = VaultProgress("Preparing copy…"), isTaskCancellable = true)
            }
            try {
                val res = withContext(Dispatchers.IO) {
                    bundle.duplicateEngine.duplicateAccount(
                        packageName = packageName,
                        sourceSlotId = sourceSlotId,
                        newName = newName,
                        colorKey = colorKey,
                        includeExternal = includeExternal,
                        isCancelled = { taskCancelFlag.get() },
                        onProgress = { p -> _uiState.update { it.copy(activeTaskProgress = p) } }
                    )
                }
                handleEngineResult(res, successMsg = "Account duplicated") {
                    refreshAllInternal(bundle, refreshSizesInBackground = true)
                }
            } catch (_: CancellationException) {
                _events.emit(UiEvent.Message("Duplicate cancelled. No account was changed."))
            } finally {
                _uiState.update { it.copy(activeTaskProgress = null, isTaskCancellable = false) }
            }
        }
    }

    fun cancelActiveTask() {
        taskCancelFlag.set(true)
    }

    fun resetAccount(packageName: String, slotId: String) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.resetAccount(packageName, slotId)
            }
            when (res) {
                is EngineResult.Ok -> {
                    _events.emit(UiEvent.ConfirmHaptic)
                    AdvancedAppTools.record("Reset account", true, "moved_to_trash")
                    val item = res.value
                    if (item != null) {
                        _events.emit(UiEvent.UndoTrash("Account reset. Old data moved to Trash.", item))
                    } else {
                        _events.emit(UiEvent.Message("Account reset"))
                    }
                    refreshAllInternal(bundle, refreshSizesInBackground = false)
                }
                is EngineResult.Err -> {
                    recordRecoveryErrorIfNeeded(res)
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Error(AppErrorUi(res.title, res.detail, res.nextStep, res.diagnosticReport)))
                }
            }
        }
    }

    fun deleteParkedAccount(packageName: String, slotId: String) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.deleteParkedAccount(packageName, slotId)
            }
            when (res) {
                is EngineResult.Ok -> {
                    _events.emit(UiEvent.ConfirmHaptic)
                    AdvancedAppTools.record("Delete account", true, "moved_to_trash")
                    _events.emit(UiEvent.UndoTrash("Moved ${res.value.displayName} to Trash", res.value))
                    refreshAllInternal(bundle, refreshSizesInBackground = false)
                }
                is EngineResult.Err -> {
                    recordRecoveryErrorIfNeeded(res)
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Error(AppErrorUi(res.title, res.detail, res.nextStep, res.diagnosticReport)))
                }
            }
        }
    }

    fun removeAppKeepAccount(packageName: String, keepSlotId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.removeAppKeepAccount(packageName, keepSlotId)
            }
            handleEngineResult(res, successMsg = "Removed from HollowSpace. Chosen account stayed live.") {
                prefsRepo.clearRevertedToMainPackage(packageName)
                refreshAllInternal(bundle, refreshSizesInBackground = false)
                loadInstalledAppsInternal()
                onDone()
            }
        }
    }

    // ---- Trash ----

    fun restoreTrashItem(item: TrashItem) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) {
                bundle.switchMachine.restoreTrashItem(item)
            }
            handleEngineResult(res, successMsg = "Restored ${item.displayName}") {
                refreshAllInternal(bundle, refreshSizesInBackground = false)
            }
        }
    }

    fun deleteTrashForever(trashId: String) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) { bundle.switchMachine.deleteTrashForever(trashId) }
            handleEngineResult(res, successMsg = "Deleted permanently") {
                AdvancedAppTools.record("Delete trash item", true)
                refreshAllInternal(bundle, refreshSizesInBackground = false)
            }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) { bundle.switchMachine.emptyTrash() }
            handleEngineResult(res, successMsg = "Trash emptied") {
                val count = (res as? EngineResult.Ok)?.value ?: 0
                AdvancedAppTools.record("Empty trash", true, "removed=$count")
                refreshAllInternal(bundle, refreshSizesInBackground = false)
            }
        }
    }

    // ---- Encrypted Backup / Restore (SAF) ----

    fun exportEncryptedBackup(packageName: String, slotId: String, password: CharArray, targetUri: Uri) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: run {
                password.fill('\u0000')
                return@launch
            }
            _uiState.update {
                it.copy(activeTaskProgress = VaultProgress("Preparing encrypted backup…"), isTaskCancellable = false)
            }
            val res = withContext(Dispatchers.IO) {
                val out = appContext.contentResolver.openOutputStream(targetUri)
                    ?: run {
                        password.fill('\u0000')
                        return@withContext EngineResult.Err("Cannot write file", "Destination could not be opened.", "Choose another folder.")
                    }
                out.use {
                    bundle.backupEngine.exportBackup(
                        packageName = packageName,
                        slotId = slotId,
                        password = password,
                        outputStream = it,
                        onProgress = { p -> _uiState.update { s -> s.copy(activeTaskProgress = p) } }
                    )
                }
            }
            _uiState.update { it.copy(activeTaskProgress = null) }
            handleEngineResult(res, successMsg = "Encrypted backup saved") {
                AdvancedAppTools.record("Export backup", true)
            }
        }
    }

    fun restoreEncryptedBackup(password: CharArray, sourceUri: Uri) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: run {
                password.fill('\u0000')
                return@launch
            }
            _uiState.update {
                it.copy(activeTaskProgress = VaultProgress("Opening encrypted backup…"), isTaskCancellable = false)
            }
            val res = withContext(Dispatchers.IO) {
                val inp = appContext.contentResolver.openInputStream(sourceUri)
                    ?: run {
                        password.fill('\u0000')
                        return@withContext EngineResult.Err("Cannot read file", "Backup file could not be opened.", "Select the backup file again.")
                    }
                inp.use {
                    bundle.backupEngine.restoreBackupToNewSlot(
                        password = password,
                        inputStream = it,
                        onProgress = { p -> _uiState.update { s -> s.copy(activeTaskProgress = p) } }
                    )
                }
            }
            _uiState.update { it.copy(activeTaskProgress = null) }
            handleEngineResult(res, successMsg = "Restored backup into a new account") {
                AdvancedAppTools.record("Restore backup", true)
                refreshAllInternal(bundle, refreshSizesInBackground = true)
            }
        }
    }

    // ---- Advanced Privacy & Maintenance Tools ----

    fun loadPrivacyForApp(app: ManagedAppRecord) {
        viewModelScope.launch {
            val (notif, bg, clip) = withContext(Dispatchers.IO) {
                AdvancedAppTools.queryAppOpsState(app.packageName)
            }
            _uiState.update {
                it.copy(
                    privacyMap = it.privacyMap + (app.packageName to AppPrivacyUi(
                        packageName = app.packageName,
                        isNetBlocked = app.isNetBlocked,
                        isNotifMuted = notif,
                        isBgRestricted = bg,
                        isClipboardBlocked = clip
                    ))
                )
            }
        }
    }

    fun toggleFreeze(app: ManagedAppRecord) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext)
            if (bundle != null) {
                val guard = withContext(Dispatchers.IO) {
                    bundle.globalLock.withLock { bundle.recoveryEngine.ensureSafeToProceed() }
                }
                if (guard is EngineResult.Err) {
                    recordRecoveryErrorIfNeeded(guard)
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Error(AppErrorUi(guard.title, guard.detail, guard.nextStep, guard.diagnosticReport)))
                    return@launch
                }
                val res = withContext(Dispatchers.IO) {
                    bundle.globalLock.withLock {
                        AdvancedAppTools.setPackageFrozen(app.packageName, !app.isFrozen)
                    }
                }
                if (res.isSuccess) {
                    _events.emit(UiEvent.ConfirmHaptic)
                    _events.emit(UiEvent.Message(if (app.isFrozen) "App unfrozen" else "App frozen"))
                    refreshAll()
                } else {
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(UiEvent.Error(AppErrorUi("Action failed", res.exceptionOrNull()?.message.orEmpty(), "Try again.")))
                }
            } else {
                _events.emit(UiEvent.Error(AppErrorUi("Root helper unavailable", "Could not connect to root service.", "Check root access.")))
            }
        }
    }

    fun forceStopApp(packageName: String) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext)
            val res = withContext(Dispatchers.IO) {
                if (bundle != null) {
                    bundle.globalLock.withLock { AdvancedAppTools.forceStop(packageName) }
                } else {
                    AdvancedAppTools.forceStop(packageName)
                }
            }
            _events.emit(if (res.isSuccess) UiEvent.ConfirmHaptic else UiEvent.RejectHaptic)
            _events.emit(UiEvent.Message(if (res.isSuccess) "App stopped" else "Could not stop app"))
        }
    }

    fun stopAllManagedApps() {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext)
            val pkgs = _uiState.value.managedApps.map { it.packageName }
            val count = withContext(Dispatchers.IO) {
                if (bundle != null) {
                    bundle.globalLock.withLock { AdvancedAppTools.forceStopMany(pkgs) }
                } else {
                    AdvancedAppTools.forceStopMany(pkgs)
                }
            }
            _events.emit(UiEvent.ConfirmHaptic)
            _events.emit(UiEvent.Message("Stopped $count managed apps"))
        }
    }

    fun clearAppCache(packageName: String) {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext)
            if (bundle == null) {
                _events.emit(UiEvent.Error(AppErrorUi("Root helper unavailable", "Could not connect to root service.", "Check root access.")))
                return@launch
            }
            val res = withContext(Dispatchers.IO) {
                bundle.globalLock.withLock {
                    val guard = bundle.recoveryEngine.ensureSafeToProceed()
                    if (guard is EngineResult.Err) return@withLock guard
                    val r = AdvancedAppTools.clearCacheOnly(packageName)
                    if (r.isSuccess) EngineResult.Ok(Unit)
                    else EngineResult.Err("Could not clear cache", r.exceptionOrNull()?.message.orEmpty(), "Try again.")
                }
            }
            handleEngineResult(res, successMsg = "Cache cleared") {}
        }
    }

    fun toggleNetworkBlock(app: ManagedAppRecord, blocked: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                AdvancedAppTools.setNetworkBlocked(app.uid, blocked)
            }
            if (res.isSuccess) {
                _uiState.update { state ->
                    val prev = state.privacyMap[app.packageName] ?: AppPrivacyUi(app.packageName)
                    state.copy(privacyMap = state.privacyMap + (app.packageName to prev.copy(isNetBlocked = blocked)))
                }
                refreshAll()
            } else {
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(UiEvent.Message(res.exceptionOrNull()?.message ?: "Firewall failed"))
            }
        }
    }

    fun setAppOp(packageName: String, op: String, restricted: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                AdvancedAppTools.setAppOp(packageName, op, restricted)
            }
            if (res.isSuccess) {
                _uiState.update { state ->
                    val prev = state.privacyMap[packageName] ?: AppPrivacyUi(packageName)
                    val next = when (op) {
                        "POST_NOTIFICATION" -> prev.copy(isNotifMuted = restricted)
                        "RUN_IN_BACKGROUND" -> prev.copy(isBgRestricted = restricted)
                        "READ_CLIPBOARD" -> prev.copy(isClipboardBlocked = restricted)
                        else -> prev
                    }
                    state.copy(privacyMap = state.privacyMap + (packageName to next))
                }
            } else {
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(UiEvent.Message(res.exceptionOrNull()?.message ?: "Setting failed"))
            }
        }
    }

    fun runManualRecovery() {
        viewModelScope.launch {
            val bundle = TwinSpaceEngineProvider.acquire(appContext) ?: return@launch
            val res = withContext(Dispatchers.IO) { bundle.switchMachine.recover() }
            if (res is EngineResult.Ok) {
                updateRecoveryState(res.value)
                if (res.value.recoveryNeeded) {
                    _events.emit(UiEvent.RejectHaptic)
                    _events.emit(
                        UiEvent.Error(
                            AppErrorUi(
                                title = "Recovery needed",
                                detail = res.value.warning ?: res.value.summary,
                                nextStep = "Operations remain paused to protect data. Copy the diagnostic report below.",
                                diagnosticReport = res.value.diagnosticReport
                            )
                        )
                    )
                } else {
                    _events.emit(UiEvent.Message(res.value.summary))
                }
                refreshAllInternal(bundle, refreshSizesInBackground = false)
            }
        }
    }

    // ---- Preferences ----

    fun setThemeMode(mode: AppThemeMode) { viewModelScope.launch { prefsRepo.setThemeMode(mode) } }
    fun setThemePreset(presetId: String) { viewModelScope.launch { prefsRepo.setThemePresetId(presetId) } }
    fun setBackdropStyle(style: com.example.data.BackdropStyle) { viewModelScope.launch { prefsRepo.setBackdropStyle(style) } }
    fun setDynamicColor(enabled: Boolean) { viewModelScope.launch { prefsRepo.setDynamicColor(enabled) } }
    fun setPureBlack(enabled: Boolean) { viewModelScope.launch { prefsRepo.setPureBlack(enabled) } }
    fun setGlassCards(enabled: Boolean) { viewModelScope.launch { prefsRepo.setGlassCards(enabled) } }
    fun setCardOutlines(enabled: Boolean) { viewModelScope.launch { prefsRepo.setCardOutlines(enabled) } }
    fun setFloatingHeader(enabled: Boolean) { viewModelScope.launch { prefsRepo.setFloatingHeader(enabled) } }
    fun setBiometricLock(enabled: Boolean) { viewModelScope.launch { prefsRepo.setBiometricLockEnabled(enabled) } }
    fun setHideInRecents(enabled: Boolean) { viewModelScope.launch { prefsRepo.setHideInRecents(enabled) } }
    fun setAutoLaunch(enabled: Boolean) { viewModelScope.launch { prefsRepo.setAutoLaunchOnSwitch(enabled) } }
    fun setIsolateExternal(enabled: Boolean) { viewModelScope.launch { prefsRepo.setIsolateExternalByDefault(enabled) } }
    fun setShowSystemApps(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setShowSystemApps(enabled)
            loadInstalledAppsInternal()
        }
    }
    fun dismissRevertedToMainNotice(packageName: String? = null) {
        viewModelScope.launch {
            if (packageName == null) {
                prefsRepo.clearAllRevertedToMainPackages()
            } else {
                prefsRepo.clearRevertedToMainPackage(packageName)
            }
        }
    }
    fun completeOnboarding() { viewModelScope.launch { prefsRepo.setOnboardingCompleted(true) } }
    fun dismissRecoveryBanner() { _uiState.update { it.copy(recoveryBanner = null) } }
    fun dismissError() { _uiState.update { it.copy(pendingError = null) } }
    fun clearLogs() { AdvancedAppTools.clearLogs() }

    private suspend fun reconcileAndTrackReverted(bundle: VaultEngineBundle) {
        val reconciled = withContext(Dispatchers.IO) { bundle.switchMachine.reconcileBindMounts() }
        if (reconciled is EngineResult.Ok && reconciled.value.isNotEmpty()) {
            prefsRepo.addRevertedToMainPackages(reconciled.value)
        }
    }

    private fun updateRecoveryState(report: com.example.domain.RecoveryEngine.RecoveryReport) {
        if (report.recoveryNeeded) {
            val detail = report.warning ?: report.summary
            _uiState.update {
                it.copy(
                    recoveryNeeded = RecoveryNeededUi(
                        title = "Recovery needed",
                        summary = detail,
                        diagnosticReport = report.diagnosticReport.orEmpty()
                    )
                )
            }
            AdvancedAppTools.record("Recovery", false, report.summary)
        } else if (report.didRecover) {
            _uiState.update { it.copy(recoveryBanner = report.summary, recoveryNeeded = null) }
            AdvancedAppTools.record("Recovery", true, report.summary)
        } else {
            _uiState.update { it.copy(recoveryNeeded = null) }
        }
    }

    private fun recordRecoveryErrorIfNeeded(err: EngineResult.Err) {
        val diag = err.diagnosticReport ?: return
        _uiState.update {
            it.copy(
                recoveryNeeded = RecoveryNeededUi(
                    title = err.title,
                    summary = "${err.detail}\n\n${err.nextStep}",
                    diagnosticReport = diag
                )
            )
        }
        AdvancedAppTools.record("Recovery guard", false, err.detail)
    }

    private suspend fun <T> handleEngineResult(
        res: EngineResult<T>,
        successMsg: String,
        onSuccess: suspend () -> Unit
    ) {
        when (res) {
            is EngineResult.Ok -> {
                _events.emit(UiEvent.ConfirmHaptic)
                _events.emit(UiEvent.Message(res.warning ?: successMsg))
                onSuccess()
            }
            is EngineResult.Err -> {
                recordRecoveryErrorIfNeeded(res)
                _events.emit(UiEvent.RejectHaptic)
                _events.emit(UiEvent.Error(AppErrorUi(res.title, res.detail, res.nextStep, res.diagnosticReport)))
            }
        }
    }
}
