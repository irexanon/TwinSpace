package com.example.viewmodel

import android.app.Application
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SpacePreferences
import com.example.data.SpacePreferencesRepository
import com.example.root.AndroidSpace
import com.example.root.AppIsolationState
import com.example.root.CommandLogEntry
import com.example.root.DataSnapshot
import com.example.root.HostAppInfo
import com.example.root.ProfileSlotQuota
import com.example.root.RootEnvironment
import com.example.root.RootShell
import com.example.root.RootSpaceEngine
import com.example.root.SpaceApp
import com.example.root.SpaceCreationMode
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

data class RootSpaceUiState(
    val environment: RootEnvironment = RootEnvironment(isChecking = true),
    val profileQuotas: ProfileSlotQuota = ProfileSlotQuota(),
    /** Real isolated OS spaces only (Android Primary User 0 is never listed as a space). */
    val spaces: List<AndroidSpace> = emptyList(),
    val selectedSpaceId: Int? = null,
    val spaceApps: List<SpaceApp> = emptyList(),
    val hostApps: List<HostAppInfo> = emptyList(),
    val snapshots: List<DataSnapshot> = emptyList(),
    val isLoadingSpaces: Boolean = true,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val inspectedApp: SpaceApp? = null,
    val inspectedIsolation: AppIsolationState = AppIsolationState(),
    val isLoadingIsolation: Boolean = false,
    val selectedBatchPackages: Set<String> = emptySet(),
    val clonerTargetSpaceId: Int? = null,
    val clonerQuery: String = ""
) {
    val activeSpace: AndroidSpace?
        get() = selectedSpaceId?.let { id -> spaces.firstOrNull { it.userId == id } } ?: spaces.firstOrNull()

    val totalClonedApps: Int
        get() = spaces.sumOf { it.appCount }
}

class RootSpaceViewModel(application: Application) : AndroidViewModel(application) {

    private val shell = RootShell()
    private val engine = RootSpaceEngine(application.applicationContext, shell)
    private val prefsRepo = SpacePreferencesRepository(application.applicationContext)

    val preferences: StateFlow<SpacePreferences> = prefsRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SpacePreferences()
    )

    val commandLog: StateFlow<List<CommandLogEntry>> = shell.commandLog

    private val _uiState = MutableStateFlow(RootSpaceUiState())
    val uiState: StateFlow<RootSpaceUiState> = _uiState.asStateFlow()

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
            _uiState.update { it.copy(isLoadingSpaces = true) }
            val prefs = prefsRepo.preferencesFlow.first()
            val env = shell.probeEnvironment()
            val quotas = engine.readProfileQuotas(env.isRootGranted)
            val realSpaces = engine.listSpaces(env.isRootGranted, prefs.spaceNicknames)

            val spacePkgMap = mutableMapOf<Int, Set<String>>()
            val updatedSpaces = realSpaces.map { space ->
                val apps = engine.listAppsInSpace(
                    userId = space.userId,
                    isRootGranted = env.isRootGranted,
                    includeSystem = prefs.showSystemApps,
                    autoFreezeKeys = prefs.autoFreezeKeys
                )
                spacePkgMap[space.userId] = apps.map { it.packageName }.toSet()
                val frozenCount = apps.count { it.isFrozen }
                val vaultLocked = !space.isRunning || (apps.isNotEmpty() && frozenCount == apps.size)
                space.copy(
                    appCount = apps.size,
                    frozenCount = frozenCount,
                    isVaultLocked = vaultLocked
                )
            }

            val currentSelected = _uiState.value.selectedSpaceId
            val effectiveSpaceId = when {
                currentSelected != null && updatedSpaces.any { it.userId == currentSelected } -> currentSelected
                updatedSpaces.isNotEmpty() -> updatedSpaces.first().userId
                else -> null
            }

            val activeApps = if (effectiveSpaceId != null) {
                engine.listAppsInSpace(
                    userId = effectiveSpaceId,
                    isRootGranted = env.isRootGranted,
                    includeSystem = prefs.showSystemApps,
                    autoFreezeKeys = prefs.autoFreezeKeys
                )
            } else emptyList()

            val hostApps = engine.listHostApps(prefs.showSystemApps, spacePkgMap)
            val snapshots = withContext(Dispatchers.IO) { engine.listSnapshots() }
            val defaultTarget = _uiState.value.clonerTargetSpaceId
                ?.takeIf { id -> updatedSpaces.any { it.userId == id } }
                ?: updatedSpaces.firstOrNull()?.userId

            _uiState.update {
                it.copy(
                    environment = env,
                    profileQuotas = quotas,
                    spaces = updatedSpaces,
                    selectedSpaceId = effectiveSpaceId,
                    spaceApps = activeApps,
                    hostApps = hostApps,
                    snapshots = snapshots,
                    clonerTargetSpaceId = defaultTarget,
                    isLoadingSpaces = false
                )
            }
        }
    }

    fun selectSpace(userId: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(selectedSpaceId = userId, isLoadingSpaces = true) }
            val prefs = preferences.value
            val apps = engine.listAppsInSpace(
                userId = userId,
                isRootGranted = _uiState.value.environment.isRootGranted,
                includeSystem = prefs.showSystemApps,
                autoFreezeKeys = prefs.autoFreezeKeys
            )
            _uiState.update { it.copy(spaceApps = apps, isLoadingSpaces = false) }
        }
    }

    fun createSpace(
        name: String,
        mode: SpaceCreationMode,
        autoTrimBloat: Boolean,
        hideEssentialIcons: Boolean
    ) {
        if (!requireRoot()) return
        runBusy("Creating ${mode.title} \"$name\"…") {
            val result = engine.createSpace(name, mode, autoTrimBloat, hideEssentialIcons)
            result.onSuccess { created ->
                prefsRepo.setSpaceNickname(created.userId, name)
                val trimNote = if (created.trimResult.removedCount > 0) {
                    " · stripped ${created.trimResult.removedCount} bloat apps"
                } else ""
                emitMessage("Created $name$trimNote")
                _uiState.update { it.copy(selectedSpaceId = created.userId, clonerTargetSpaceId = created.userId) }
                refreshAll()
            }.onFailure { err ->
                emitMessage(err.message ?: "Could not create space")
            }
        }
    }

    fun trimSpaceBloat(space: AndroidSpace) {
        if (!requireRoot()) return
        val prefs = preferences.value
        runBusy("Stripping system bloat from ${space.displayName}…") {
            val userPkgs = engine.listAppsInSpace(
                userId = space.userId,
                isRootGranted = true,
                includeSystem = false,
                autoFreezeKeys = prefs.autoFreezeKeys
            ).map { it.packageName }.toSet()

            val res = engine.trimSystemBloat(
                userId = space.userId,
                keepUserPackages = userPkgs,
                hideOptionalLauncherIcons = prefs.hideEssentialIcons
            )
            emitMessage(
                if (res.removedCount > 0) "Removed ${res.removedCount} duplicate system app(s) from ${space.displayName}"
                else "${space.displayName} is already clean"
            )
            refreshAll()
        }
    }

    fun trimAllSpacesBloat() {
        if (!requireRoot()) return
        val spaces = _uiState.value.spaces
        if (spaces.isEmpty()) {
            emitMessage("No spaces to clean yet")
            return
        }
        val prefs = preferences.value
        runBusy("Cleaning system bloat across ${spaces.size} space(s)…") {
            var total = 0
            spaces.forEach { space ->
                val userPkgs = engine.listAppsInSpace(
                    userId = space.userId,
                    isRootGranted = true,
                    includeSystem = false,
                    autoFreezeKeys = prefs.autoFreezeKeys
                ).map { it.packageName }.toSet()
                total += engine.trimSystemBloat(
                    userId = space.userId,
                    keepUserPackages = userPkgs,
                    hideOptionalLauncherIcons = prefs.hideEssentialIcons
                ).removedCount
            }
            emitMessage(
                if (total > 0) "Stripped $total duplicate system app(s) total"
                else "All spaces are already bloat-free"
            )
            refreshAll()
        }
    }

    fun toggleVaultLock(space: AndroidSpace) {
        if (!requireRoot()) return
        val lock = !space.isVaultLocked
        runBusy(if (lock) "Vault-locking ${space.displayName}…" else "Unlocking ${space.displayName}…") {
            val prefs = preferences.value
            val userPkgs = engine.listAppsInSpace(
                userId = space.userId,
                isRootGranted = true,
                includeSystem = false,
                autoFreezeKeys = prefs.autoFreezeKeys
            ).map { it.packageName }

            val res = if (lock) {
                engine.lockVaultSpace(space.userId, userPkgs)
            } else {
                engine.unlockVaultSpace(space.userId, userPkgs)
            }
            emitMessage(
                if (res.isSuccess) {
                    if (lock) "${space.displayName} locked — hidden from launcher"
                    else "${space.displayName} unlocked & active"
                } else {
                    "Vault action failed: ${res.combinedOutput}"
                }
            )
            refreshAll()
        }
    }

    fun vaultLockAllSpaces() {
        if (!requireRoot()) return
        val spaces = _uiState.value.spaces
        if (spaces.isEmpty()) {
            emitMessage("No spaces to lock")
            return
        }
        val prefs = preferences.value
        runBusy("Vault-locking all ${spaces.size} space(s)…") {
            spaces.forEach { space ->
                val userPkgs = engine.listAppsInSpace(
                    userId = space.userId,
                    isRootGranted = true,
                    includeSystem = false,
                    autoFreezeKeys = prefs.autoFreezeKeys
                ).map { it.packageName }
                engine.lockVaultSpace(space.userId, userPkgs)
            }
            emitMessage("All spaces locked & hidden from launcher")
            refreshAll()
        }
    }

    fun restorePlayStoreInSpace(space: AndroidSpace) {
        if (!requireRoot()) return
        runBusy("Restoring Play Store in ${space.displayName}…") {
            val res = engine.restorePlayStore(space.userId)
            emitMessage(
                if (res.isSuccess) "Play Store restored in ${space.displayName}"
                else "Failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun toggleSpacePower(space: AndroidSpace) {
        if (!requireRoot()) return
        runBusy(if (space.isRunning) "Pausing ${space.displayName}…" else "Starting ${space.displayName}…") {
            val res = if (space.isRunning) engine.stopSpace(space.userId) else engine.startSpace(space.userId)
            emitMessage(
                if (res.isSuccess) {
                    if (space.isRunning) "${space.displayName} paused" else "${space.displayName} started"
                } else {
                    "Action failed: ${res.combinedOutput}"
                }
            )
            refreshAll()
        }
    }

    fun deleteSpace(space: AndroidSpace) {
        if (!requireRoot()) return
        runBusy("Deleting ${space.displayName}…") {
            val res = engine.removeSpace(space.userId)
            if (res.isSuccess) {
                prefsRepo.setSpaceNickname(space.userId, "")
                emitMessage("Deleted ${space.displayName}")
                _uiState.update { it.copy(selectedSpaceId = null) }
            } else {
                emitMessage("Delete failed: ${res.combinedOutput}")
            }
            refreshAll()
        }
    }

    fun installUnlockModule() {
        if (!requireRoot()) return
        runBusy("Installing TwinSpace Magisk/KernelSU module…") {
            val res = engine.installUnlockModule()
            emitMessage(
                if (res.isSuccess) "Module installed — reboot device to activate"
                else "Module install failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun removeUnlockModule() {
        if (!requireRoot()) return
        runBusy("Marking module for removal…") {
            val res = engine.removeUnlockModule()
            emitMessage(
                if (res.isSuccess) "Module marked for removal on next reboot"
                else "Remove failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun boostMaxUsers() {
        if (!requireRoot()) return
        runBusy("Raising multi-user limit to 32…") {
            val res = engine.boostMaxUsers(32)
            emitMessage(if (res.isSuccess) "Multi-user limit raised to 32" else "Failed: ${res.combinedOutput}")
            refreshAll()
        }
    }

    fun updateClonerQuery(query: String) {
        _uiState.update { it.copy(clonerQuery = query) }
    }

    fun selectClonerTargetSpace(userId: Int) {
        _uiState.update { it.copy(clonerTargetSpaceId = userId) }
    }

    fun toggleBatchPackage(packageName: String) {
        _uiState.update { state ->
            val next = state.selectedBatchPackages.toMutableSet()
            if (!next.add(packageName)) next.remove(packageName)
            state.copy(selectedBatchPackages = next)
        }
    }

    fun clearBatchSelection() {
        _uiState.update { it.copy(selectedBatchPackages = emptySet()) }
    }

    fun cloneSingleOrBatch(packages: List<String>, targetUserId: Int) {
        if (!requireRoot()) return
        if (packages.isEmpty()) return
        val targetName = _uiState.value.spaces.firstOrNull { it.userId == targetUserId }?.displayName ?: "Space #$targetUserId"
        runBusy("Cloning ${packages.size} app(s) into $targetName…") {
            var ok = 0
            var fail = 0
            packages.forEachIndexed { idx, pkg ->
                _uiState.update { it.copy(busyMessage = "Cloning ${idx + 1}/${packages.size}: $pkg") }
                val res = engine.cloneAppToSpace(pkg, targetUserId)
                if (res.isSuccess) ok++ else fail++
            }
            _uiState.update { it.copy(selectedBatchPackages = emptySet(), selectedSpaceId = targetUserId) }
            emitMessage(
                if (fail == 0) "Cloned $ok app(s) into $targetName"
                else "Cloned $ok/${packages.size} ($fail failed)"
            )
            refreshAll()
        }
    }

    fun installExternalApk(uri: Uri, targetUserId: Int) {
        if (!requireRoot()) return
        val targetName = _uiState.value.spaces.firstOrNull { it.userId == targetUserId }?.displayName ?: "Space #$targetUserId"
        runBusy("Installing APK into $targetName…") {
            val res = engine.installApkToSpace(uri, targetUserId)
            emitMessage(
                if (res.isSuccess) "APK installed into $targetName"
                else "APK install failed: ${res.combinedOutput}"
            )
            refreshAll()
        }
    }

    fun launchApp(app: SpaceApp) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.launchAppInSpace(app.packageName, app.userId)
            if (!res.isSuccess) {
                emitMessage("Launch failed: ${res.combinedOutput}")
            }
            _uiState.value.selectedSpaceId?.let { selectSpace(it) }
        }
    }

    fun inspectApp(app: SpaceApp) {
        _uiState.update {
            it.copy(
                inspectedApp = app,
                inspectedIsolation = AppIsolationState(isNetBlocked = app.isNetBlocked),
                isLoadingIsolation = _uiState.value.environment.isRootGranted
            )
        }
        if (_uiState.value.environment.isRootGranted) {
            viewModelScope.launch {
                val iso = engine.readAppIsolationState(app.packageName, app.userId, app.uid)
                _uiState.update {
                    it.copy(
                        inspectedIsolation = iso,
                        isLoadingIsolation = false
                    )
                }
            }
        }
    }

    fun dismissInspector() {
        _uiState.update { it.copy(inspectedApp = null) }
    }

    fun toggleFreeze(app: SpaceApp) {
        if (!requireRoot()) return
        val freeze = !app.isFrozen
        runBusy(if (freeze) "Freezing ${app.label}…" else "Unfreezing ${app.label}…") {
            val res = engine.setAppFrozen(app.packageName, app.userId, freeze)
            emitMessage(
                if (res.isSuccess) {
                    if (freeze) "${app.label} frozen & hidden" else "${app.label} unfrozen"
                } else {
                    "Freeze failed: ${res.combinedOutput}"
                }
            )
            refreshSpaceAndInspector(app.packageName, app.userId)
        }
    }

    fun forceStopApp(app: SpaceApp) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.forceStopApp(app.packageName, app.userId)
            emitMessage(if (res.isSuccess) "${app.label} stopped" else "Stop failed: ${res.combinedOutput}")
            selectSpace(app.userId)
        }
    }

    fun clearAppCache(app: SpaceApp) {
        if (!requireRoot()) return
        runBusy("Clearing cache for ${app.label}…") {
            val res = engine.clearCache(app.packageName, app.userId)
            emitMessage(if (res.isSuccess) "Cleared cache for ${app.label}" else "Clear cache failed: ${res.combinedOutput}")
        }
    }

    fun clearAppData(app: SpaceApp) {
        if (!requireRoot()) return
        runBusy("Resetting ${app.label}…") {
            val res = engine.clearData(app.packageName, app.userId)
            emitMessage(if (res.isSuccess) "Reset data for ${app.label}" else "Reset failed: ${res.combinedOutput}")
            selectSpace(app.userId)
        }
    }

    fun uninstallFromSpace(app: SpaceApp) {
        if (!requireRoot()) return
        runBusy("Removing ${app.label}…") {
            val res = engine.uninstallFromSpace(app.packageName, app.userId)
            emitMessage(
                if (res.isSuccess) "Removed ${app.label} from space"
                else "Remove failed: ${res.combinedOutput}"
            )
            dismissInspector()
            refreshAll()
        }
    }

    fun setNetworkBlocked(app: SpaceApp, blocked: Boolean) {
        if (!requireRoot()) return
        if (app.uid <= 10000) {
            emitMessage("UID unavailable for ${app.label}")
            return
        }
        viewModelScope.launch {
            val res = engine.setNetworkBlocked(app.uid, blocked)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isNetBlocked = blocked)) }
                emitMessage(if (blocked) "Internet blocked for ${app.label}" else "Internet restored for ${app.label}")
                selectSpace(app.userId)
            } else {
                emitMessage("Firewall rule failed: ${res.combinedOutput}")
            }
        }
    }

    fun setNotificationMuted(app: SpaceApp, muted: Boolean) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.setNotificationMuted(app.packageName, app.userId, muted)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isNotifMuted = muted)) }
                emitMessage(if (muted) "Notifications muted" else "Notifications allowed")
            } else {
                emitMessage("AppOps failed: ${res.combinedOutput}")
            }
        }
    }

    fun setBackgroundRestricted(app: SpaceApp, restricted: Boolean) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.setBackgroundRestricted(app.packageName, app.userId, restricted)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isBgRestricted = restricted)) }
                emitMessage(if (restricted) "Background run restricted" else "Background run allowed")
            } else {
                emitMessage("AppOps failed: ${res.combinedOutput}")
            }
        }
    }

    fun setClipboardBlocked(app: SpaceApp, blocked: Boolean) {
        if (!requireRoot()) return
        viewModelScope.launch {
            val res = engine.setClipboardBlocked(app.packageName, app.userId, blocked)
            if (res.isSuccess) {
                _uiState.update { it.copy(inspectedIsolation = it.inspectedIsolation.copy(isClipboardBlocked = blocked)) }
                emitMessage(if (blocked) "Clipboard access blocked" else "Clipboard access allowed")
            } else {
                emitMessage("AppOps failed: ${res.combinedOutput}")
            }
        }
    }

    fun toggleAutoFreezeMark(app: SpaceApp, marked: Boolean) {
        viewModelScope.launch {
            prefsRepo.toggleAutoFreeze(app.userId, app.packageName, marked)
            _uiState.update { state ->
                val updatedInspected = state.inspectedApp?.let {
                    if (it.packageName == app.packageName && it.userId == app.userId) {
                        it.copy(isAutoFreezeMarked = marked)
                    } else it
                }
                state.copy(
                    inspectedApp = updatedInspected,
                    spaceApps = state.spaceApps.map {
                        if (it.packageName == app.packageName && it.userId == app.userId) {
                            it.copy(isAutoFreezeMarked = marked)
                        } else it
                    }
                )
            }
        }
    }

    fun freezeMarkedInSpace(userId: Int) {
        if (!requireRoot()) return
        val marked = preferences.value.autoFreezeKeys
            .filter { it.startsWith("$userId:") }
            .map { it.substringAfter(':') }
        if (marked.isEmpty()) {
            emitMessage("No apps marked for quick freeze in this space")
            return
        }
        runBusy("Freezing ${marked.size} marked app(s)…") {
            var count = 0
            marked.forEach { pkg ->
                if (engine.setAppFrozen(pkg, userId, true).isSuccess) count++
            }
            emitMessage("Frozen $count marked app(s)")
            selectSpace(userId)
        }
    }

    fun cleanRamInSpace(userId: Int) {
        if (!requireRoot()) return
        val pkgs = _uiState.value.spaceApps.filter { it.userId == userId }.map { it.packageName }
        runBusy("Stopping running apps in space…") {
            val stopped = engine.killAllSpaceProcesses(userId, pkgs)
            emitMessage("Stopped $stopped app(s)")
            selectSpace(userId)
        }
    }

    fun cleanRamAllSpaces() {
        if (!requireRoot()) return
        runBusy("Stopping all running cloned apps…") {
            val prefs = preferences.value
            var total = 0
            _uiState.value.spaces.forEach { space ->
                val apps = engine.listAppsInSpace(
                    userId = space.userId,
                    isRootGranted = true,
                    includeSystem = false,
                    autoFreezeKeys = prefs.autoFreezeKeys
                )
                total += engine.killAllSpaceProcesses(space.userId, apps.map { it.packageName })
            }
            emitMessage("Stopped $total cloned app(s)")
            refreshAll()
        }
    }

    fun createSnapshot(app: SpaceApp) {
        if (!requireRoot()) return
        runBusy("Backing up ${app.label}…") {
            val res = engine.createDataSnapshot(app.packageName, app.userId)
            res.onSuccess { snap ->
                emitMessage("Backup saved (${formatBytes(snap.sizeBytes)})")
                val list = withContext(Dispatchers.IO) { engine.listSnapshots() }
                _uiState.update { it.copy(snapshots = list) }
            }.onFailure { err ->
                emitMessage("Backup failed: ${err.message}")
            }
        }
    }

    fun restoreSnapshot(snapshot: DataSnapshot, targetUserId: Int) {
        if (!requireRoot()) return
        runBusy("Restoring ${snapshot.packageName}…") {
            val res = engine.restoreDataSnapshot(snapshot, targetUserId)
            emitMessage(
                if (res.isSuccess) "Restored backup data"
                else "Restore failed: ${res.combinedOutput}"
            )
        }
    }

    fun deleteSnapshot(snapshot: DataSnapshot) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.deleteSnapshot(snapshot)
            val list = engine.listSnapshots()
            _uiState.update { it.copy(snapshots = list) }
            emitMessage("Backup deleted")
        }
    }

    fun clearCommandLog() {
        shell.clearLog()
    }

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

    fun setAutoTrimBloat(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoTrimBloat(enabled) }
    }

    fun setHideEssentialIcons(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setHideEssentialIcons(enabled) }
    }

    fun setShowSystemApps(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setShowSystemApps(enabled)
            refreshAll()
        }
    }

    fun setSpaceNickname(userId: Int, nickname: String) {
        viewModelScope.launch {
            prefsRepo.setSpaceNickname(userId, nickname)
            refreshAll()
        }
    }

    private suspend fun refreshSpaceAndInspector(packageName: String, userId: Int) {
        val prefs = preferences.value
        val apps = engine.listAppsInSpace(
            userId = userId,
            isRootGranted = _uiState.value.environment.isRootGranted,
            includeSystem = prefs.showSystemApps,
            autoFreezeKeys = prefs.autoFreezeKeys
        )
        val refreshedApp = apps.firstOrNull { it.packageName == packageName && it.userId == userId }
        _uiState.update {
            it.copy(
                spaceApps = apps,
                inspectedApp = refreshedApp ?: it.inspectedApp
            )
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
