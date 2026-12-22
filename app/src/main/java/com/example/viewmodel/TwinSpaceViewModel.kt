package com.example.viewmodel

import android.app.Application
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SpacePreferences
import com.example.data.SpacePreferencesRepository
import com.example.root.AppIsolationState
import com.example.root.CommandLogEntry
import com.example.root.ContainerEngine
import com.example.root.ContainerSlot
import com.example.root.InstalledHostApp
import com.example.root.ManagedApp
import com.example.root.RootEnvironment
import com.example.root.RootShell
import com.example.root.SlotBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TwinSpaceUiState(
    val environment: RootEnvironment = RootEnvironment(isChecking = true),
    val managedApps: List<ManagedApp> = emptyList(),
    val hostApps: List<InstalledHostApp> = emptyList(),
    val backups: List<SlotBackup> = emptyList(),
    val vaultSizeDisplay: String = "—",
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val addQuery: String = "",
    val creatingSlotForApp: ManagedApp? = null,
    val inspectedApp: ManagedApp? = null,
    val inspectedIsolation: AppIsolationState = AppIsolationState(),
    val isLoadingIsolation: Boolean = false,
    val inspectedSlotPair: Pair<ManagedApp, ContainerSlot>? = null
) {
    val totalContainers: Int get() = managedApps.sumOf { it.slots.size }
}

class TwinSpaceViewModel(application: Application) : AndroidViewModel(application) {

    private val shell = RootShell()
    private val engine = ContainerEngine(application.applicationContext, shell)
    private val prefsRepo = SpacePreferencesRepository(application.applicationContext)

    val preferences: StateFlow<SpacePreferences> = prefsRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SpacePreferences()
    )

    val commandLog: StateFlow<List<CommandLogEntry>> = shell.commandLog

    private val _uiState = MutableStateFlow(TwinSpaceUiState())
    val uiState: StateFlow<TwinSpaceUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val iconCache = mutableMapOf<String, Drawable?>()

    init {
        refreshAll()
    }

    fun getAppIcon(packageName: String): Drawable? =
        iconCache.getOrPut(packageName) { engine.loadAppIcon(packageName) }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val prefs = prefsRepo.preferencesFlow.first()
            val env = shell.probeEnvironment()
            val managed = engine.loadManagedApps(env.isRootGranted)
            val managedCounts = managed.associate { it.packageName to it.slots.size }
            val hostApps = engine.listHostApps(prefs.showSystemApps, managedCounts)
            val vaultSize = engine.readVaultTotalSize(env.isRootGranted)
            val backups = withContext(Dispatchers.IO) { engine.listBackups() }

            _uiState.update { state ->
                val refreshedInspected = state.inspectedApp?.let { old ->
                    managed.firstOrNull { it.packageName == old.packageName }
                }
                state.copy(
                    environment = env,
                    managedApps = managed,
                    hostApps = hostApps,
                    backups = backups,
                    vaultSizeDisplay = vaultSize,
                    inspectedApp = refreshedInspected,
                    isLoading = false
                )
            }
        }
    }

    fun updateAddQuery(query: String) {
        _uiState.update { it.copy(addQuery = query) }
    }

    /** Enrolls an app into TwinSpace and immediately prompts to create its 2nd container. */
    fun enrollHostApp(hostApp: InstalledHostApp, openNewSlotSheet: Boolean = true) {
        if (!requireRoot()) return
        val extDefault = preferences.value.isolateExternalByDefault
        runBusy("Adding ${hostApp.label} to TwinSpace…") {
            val res = engine.enrollApp(hostApp.packageName, extDefault)
            res.onSuccess { managed ->
                emitMessage("${hostApp.label} added — live data saved as Main")
                refreshAll()
                if (openNewSlotSheet) {
                    _uiState.update { it.copy(creatingSlotForApp = managed) }
                }
            }.onFailure { err ->
                emitMessage("Failed to add app: ${err.message}")
            }
        }
    }

    fun openCreateSlotSheet(app: ManagedApp) {
        _uiState.update { it.copy(creatingSlotForApp = app) }
    }

    fun dismissCreateSlotSheet() {
        _uiState.update { it.copy(creatingSlotForApp = null) }
    }

    fun createSlot(
        app: ManagedApp,
        slotName: String,
        cloneActiveData: Boolean,
        includeExternal: Boolean,
        switchImmediately: Boolean
    ) {
        if (!requireRoot()) return
        dismissCreateSlotSheet()
        runBusy(if (cloneActiveData) "Duplicating ${app.label} into \"$slotName\"…" else "Creating \"$slotName\"…") {
            val res = engine.createContainerSlot(
                packageName = app.packageName,
                slotName = slotName,
                cloneActiveData = cloneActiveData,
                includeExternal = includeExternal
            )
            res.onSuccess { created ->
                if (switchImmediately) {
                    val swap = engine.switchContainer(
                        packageName = app.packageName,
                        targetSlotId = created.id,
                        autoLaunch = preferences.value.autoLaunchOnSwitch
                    )
                    emitMessage(
                        if (swap.isSuccess) "Created & switched to ${created.name}"
                        else "Created ${created.name}, but switch failed: ${swap.combinedOutput}"
                    )
                } else {
                    emitMessage("Created container \"${created.name}\" for ${app.label}")
                }
                refreshAll()
            }.onFailure { err ->
                emitMessage("Could not create container: ${err.message}")
            }
        }
    }

    fun switchToSlot(app: ManagedApp, slot: ContainerSlot, launchOverride: Boolean? = null) {
        if (!requireRoot()) return
        val shouldLaunch = launchOverride ?: preferences.value.autoLaunchOnSwitch
        runBusy("Switching ${app.label} → ${slot.name}…") {
            val res = engine.switchContainer(app.packageName, slot.id, autoLaunch = shouldLaunch)
            emitMessage(
                if (res.isSuccess) "${app.label} switched to ${slot.name}"
                else "Switch failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun launchApp(app: ManagedApp) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.launchApp(app.packageName)
            if (!res.isSuccess) {
                emitMessage("Launch failed: ${res.combinedOutput}")
            }
            refreshAll()
        }
    }

    // ---- Slot Action Sheet ----

    fun inspectSlot(app: ManagedApp, slot: ContainerSlot) {
        _uiState.update { it.copy(inspectedSlotPair = app to slot) }
    }

    fun dismissSlotInspector() {
        _uiState.update { it.copy(inspectedSlotPair = null) }
    }

    fun renameSlot(app: ManagedApp, slot: ContainerSlot, newName: String) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.renameSlot(app.packageName, slot.id, newName)
            emitMessage(if (res.isSuccess) "Renamed to $newName" else "Rename failed: ${res.combinedOutput}")
            dismissSlotInspector()
            refreshAll()
        }
    }

    fun backupSlot(app: ManagedApp, slot: ContainerSlot) {
        if (!requireRoot()) return
        runBusy("Backing up ${app.label} (${slot.name})…") {
            val res = engine.backupSlot(app.packageName, slot.id, slot.isActive)
            res.onSuccess { b ->
                emitMessage("Backup saved (${formatBytes(b.sizeBytes)})")
                val list = withContext(Dispatchers.IO) { engine.listBackups() }
                _uiState.update { it.copy(backups = list) }
            }.onFailure { err ->
                emitMessage(err.message ?: "Backup failed")
            }
        }
    }

    fun deleteBackup(backup: SlotBackup) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.deleteBackup(backup)
            val list = engine.listBackups()
            _uiState.update { it.copy(backups = list) }
            emitMessage("Backup deleted")
        }
    }

    fun resetSlot(app: ManagedApp, slot: ContainerSlot) {
        if (!requireRoot()) return
        dismissSlotInspector()
        runBusy("Resetting ${slot.name}…") {
            val res = engine.resetSlot(app.packageName, slot.id)
            emitMessage(if (res.isSuccess) "Reset ${slot.name} to fresh state" else "Reset failed: ${res.combinedOutput}")
            refreshAll()
        }
    }

    fun deleteSlot(app: ManagedApp, slot: ContainerSlot) {
        if (!requireRoot()) return
        dismissSlotInspector()
        runBusy("Deleting container ${slot.name}…") {
            val res = engine.deleteParkedSlot(app.packageName, slot.id)
            emitMessage(if (res.isSuccess) "Deleted container ${slot.name}" else res.combinedOutput.ifBlank { "Delete failed" })
            refreshAll()
        }
    }

    // ---- App Privacy & Controls Sheet ----

    fun inspectAppPrivacy(app: ManagedApp) {
        _uiState.update {
            it.copy(
                inspectedApp = app,
                inspectedIsolation = AppIsolationState(isNetBlocked = app.isNetBlocked),
                isLoadingIsolation = it.environment.isRootGranted
            )
        }
        if (_uiState.value.environment.isRootGranted) {
            viewModelScope.launch {
                val iso = engine.readAppIsolationState(app.packageName, app.uid)
                _uiState.update { it.copy(inspectedIsolation = iso, isLoadingIsolation = false) }
            }
        }
    }

    fun dismissAppPrivacy() {
        _uiState.update { it.copy(inspectedApp = null) }
    }

    fun toggleFreezeApp(app: ManagedApp) {
        if (!requireRoot()) return
        val freeze = !app.isFrozen
        runBusy(if (freeze) "Freezing ${app.label}…" else "Unfreezing ${app.label}…") {
            val res = engine.setAppFrozen(app.packageName, freeze)
            emitMessage(
                if (res.isSuccess) if (freeze) "${app.label} frozen" else "${app.label} unfrozen"
                else "Freeze failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun forceStopApp(app: ManagedApp) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.forceStopApp(app.packageName)
            emitMessage(if (res.isSuccess) "${app.label} stopped" else "Stop failed: ${res.combinedOutput}")
            refreshAll()
        }
    }

    fun clearAppCache(app: ManagedApp) {
        if (!requireRoot()) return
        runBusy("Clearing cache for ${app.label}…") {
            val res = engine.clearCache(app.packageName)
            emitMessage(if (res.isSuccess) "Cleared cache for ${app.label}" else "Failed: ${res.combinedOutput}")
        }
    }

    fun unenrollApp(app: ManagedApp) {
        if (!requireRoot()) return
        dismissAppPrivacy()
        runBusy("Removing ${app.label} from TwinSpace…") {
            val res = engine.unenrollApp(app.packageName)
            emitMessage(
                if (res.isSuccess) "Removed ${app.label} (active account untouched)"
                else "Remove failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun setNetworkBlocked(app: ManagedApp, blocked: Boolean) {
        if (!requireRoot()) return
        if (app.uid <= 10000) {
            emitMessage("UID unavailable for ${app.label}")
            return
        }
        viewModelScope.launch {
            val res = engine.setNetworkBlocked(app.uid, blocked)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isNetBlocked = blocked)) }
                emitMessage(if (blocked) "Internet blocked for ${app.label}" else "Internet restored")
                refreshAll()
            } else {
                emitMessage("Firewall failed: ${res.combinedOutput}")
            }
        }
    }

    fun setNotificationMuted(app: ManagedApp, muted: Boolean) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.setNotificationMuted(app.packageName, muted)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isNotifMuted = muted)) }
                emitMessage(if (muted) "Notifications muted" else "Notifications allowed")
            } else {
                emitMessage("AppOps failed: ${res.combinedOutput}")
            }
        }
    }

    fun setBackgroundRestricted(app: ManagedApp, restricted: Boolean) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.setBackgroundRestricted(app.packageName, restricted)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isBgRestricted = restricted)) }
                emitMessage(if (restricted) "Background run restricted" else "Background run allowed")
            } else {
                emitMessage("AppOps failed: ${res.combinedOutput}")
            }
        }
    }

    fun setClipboardBlocked(app: ManagedApp, blocked: Boolean) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.setClipboardBlocked(app.packageName, blocked)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isClipboardBlocked = blocked)) }
                emitMessage(if (blocked) "Clipboard read blocked" else "Clipboard read allowed")
            } else {
                emitMessage("AppOps failed: ${res.combinedOutput}")
            }
        }
    }

    // ---- Global Root Vault Maintenance ----

    fun stopAllManagedApps() {
        if (!requireRoot()) return
        val pkgs = _uiState.value.managedApps.map { it.packageName }
        if (pkgs.isEmpty()) {
            emitMessage("No apps managed yet")
            return
        }
        runBusy("Stopping ${pkgs.size} managed app(s)…") {
            val count = engine.stopAllManagedApps(pkgs)
            emitMessage("Cleanly stopped $count app(s)")
            refreshAll()
        }
    }

    fun verifyVault() {
        if (!requireRoot()) return
        runBusy("Verifying TwinSpace vault…") {
            val res = engine.verifyVault()
            emitMessage(if (res.isSuccess) res.stdout.trim().ifBlank { "Vault OK" } else "Vault check failed: ${res.combinedOutput}")
            refreshAll()
        }
    }

    fun clearCommandLog() {
        shell.clearLog()
    }

    // ---- Theme & Settings ----

    fun setThemePreset(presetId: String) {
        viewModelScope.launch { prefsRepo.setThemePreset(presetId) }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setBgAnimation(style: String) {
        viewModelScope.launch { prefsRepo.setBgAnimation(style) }
    }

    fun setHeaderStyle(style: String) {
        viewModelScope.launch { prefsRepo.setHeaderStyle(style) }
    }

    fun setGlassCards(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setGlassCards(enabled) }
    }

    fun setCardOutlines(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setCardOutlines(enabled) }
    }

    fun setPureBlack(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setPureBlack(enabled) }
    }

    fun setAutoLaunchOnSwitch(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoLaunchOnSwitch(enabled) }
    }

    fun setIsolateExternalByDefault(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setIsolateExternalByDefault(enabled) }
    }

    fun setShowSystemApps(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setShowSystemApps(enabled)
            refreshAll()
        }
    }

    private fun requireRoot(): Boolean {
        if (_uiState.value.environment.isRootGranted) return true
        emitMessage("Grant root access (Magisk, KernelSU, or APatch) to continue")
        return false
    }

    private fun runBusy(message: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = message) }
            try {
                block()
            } finally {
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            }
        }
    }

    private fun emitMessage(text: String) {
        _toastEvents.tryEmit(text)
    }

    companion object {
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format("%.1f KB", kb)
            val mb = kb / 1024.0
            return String.format("%.2f MB", mb)
        }
    }
}
