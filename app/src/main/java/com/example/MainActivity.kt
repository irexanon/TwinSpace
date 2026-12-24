package com.example

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ShortcutHelper
import com.example.domain.AccountSlot
import com.example.domain.ManagedAppRecord
import com.example.domain.SwitchEngineMode
import com.example.ui.components.AccountActionsSheet
import com.example.ui.components.AppPrivacySheet
import com.example.ui.components.ConfirmSheet
import com.example.ui.components.CreateAccountSheet
import com.example.ui.components.HollowIntroOverlay
import com.example.ui.components.IntroRule
import com.example.ui.components.PasswordSheet
import com.example.ui.components.PrimaryButton
import com.example.ui.components.RemoveAppSheet
import com.example.ui.screens.AboutLimitsScreen
import com.example.ui.screens.AccountsScreen
import com.example.ui.screens.AddAppScreen
import com.example.ui.screens.AdvancedScreen
import com.example.ui.screens.AppDetailScreen
import com.example.ui.screens.AppearanceScreen
import com.example.ui.screens.BackupsScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.ProbeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TrashScreen
import com.example.ui.theme.AnimatedBackdrop
import com.example.ui.theme.Motion
import com.example.ui.theme.Radii
import com.example.ui.theme.Spacing
import com.example.ui.theme.TwinHaptics
import com.example.ui.theme.TwinSpaceTheme
import com.example.ui.theme.TwinTheme
import com.example.ui.theme.pressScale
import com.example.ui.theme.rememberReducedMotion
import com.example.viewmodel.AppErrorUi
import com.example.viewmodel.TwinSpaceViewModel
import com.example.viewmodel.UiEvent
import kotlinx.coroutines.launch

private sealed class SubRoute {
    data object None : SubRoute()
    data object AddApp : SubRoute()
    data object Settings : SubRoute()
    data class AppDetail(val packageName: String) : SubRoute()
    data object Appearance : SubRoute()
    data object Trash : SubRoute()
    data object Backups : SubRoute()
    data object Diagnostics : SubRoute()
    data object Probe : SubRoute()
    data object Advanced : SubRoute()
    data object About : SubRoute()
}

private val SubRouteSaver: Saver<SubRoute, String> = Saver(
    save = { route ->
        when (route) {
            SubRoute.None -> "none"
            SubRoute.AddApp -> "add_app"
            SubRoute.Settings -> "settings"
            is SubRoute.AppDetail -> "detail:${route.packageName}"
            SubRoute.Appearance -> "appearance"
            SubRoute.Trash -> "trash"
            SubRoute.Backups -> "backups"
            SubRoute.Diagnostics -> "diagnostics"
            SubRoute.Probe -> "probe"
            SubRoute.Advanced -> "advanced"
            SubRoute.About -> "about"
        }
    },
    restore = { raw ->
        when {
            raw == "add_app" -> SubRoute.AddApp
            raw == "settings" -> SubRoute.Settings
            raw.startsWith("detail:") -> {
                val pkg = raw.removePrefix("detail:")
                if (pkg.isNotBlank()) SubRoute.AppDetail(pkg) else SubRoute.None
            }
            raw == "appearance" -> SubRoute.Appearance
            raw == "trash" -> SubRoute.Trash
            raw == "backups" -> SubRoute.Backups
            raw == "diagnostics" -> SubRoute.Diagnostics
            raw == "probe" -> SubRoute.Probe
            raw == "advanced" -> SubRoute.Advanced
            raw == "about" -> SubRoute.About
            else -> SubRoute.None
        }
    }
)

class MainActivity : FragmentActivity() {

    private val viewModel: TwinSpaceViewModel by viewModels()
    private var isAuthenticatingBiometric = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.handleShortcutIntent(intent)

        val animatorScale = runCatching {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        val launcherStart = IntroRule.isLauncherStart(
            action = intent?.action,
            hasLauncherCategory = intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true,
            flags = intent?.flags ?: 0
        )
        val playIntro = IntroRule.shouldPlay(
            recreated = savedInstanceState != null,
            animatorScale = animatorScale,
            launcherStart = launcherStart
        )
        val introDurationMs = IntroRule.durationMs(animatorScale = animatorScale)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            var showIntro by remember { mutableStateOf(playIntro) }

            LaunchedEffect(state.preferences.hideInRecents) {
                if (state.preferences.hideInRecents) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            TwinSpaceTheme(preferences = state.preferences) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (state.lockedByBiometric) {
                        val unavailable = state.authUnavailableReason
                        BiometricLockScreen(
                            unavailableReason = unavailable,
                            canOpenSecuritySettings = unavailable?.contains("set up", ignoreCase = true) == true,
                            onUnlockClick = { promptBiometric { viewModel.unlockBiometric() } },
                            onOpenSecuritySettings = {
                                runCatching {
                                    startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                                }
                            }
                        )
                        LaunchedEffect(state.lockedByBiometric, unavailable == null, showIntro) {
                            if (state.lockedByBiometric && unavailable == null && !showIntro) {
                                promptBiometric { viewModel.unlockBiometric() }
                            }
                        }
                    } else {
                        TwinSpaceAppRoot(viewModel = viewModel)
                    }

                    if (showIntro) {
                        HollowIntroOverlay(
                            durationMs = introDurationMs,
                            onFinished = { showIntro = false }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleShortcutIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isAuthenticatingBiometric && !isChangingConfigurations) {
            viewModel.onAppBackgrounded()
        }
    }

    private fun promptBiometric(onSuccess: () -> Unit) {
        val manager = BiometricManager.from(this)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val status = manager.canAuthenticate(authenticators)
        if (status != BiometricManager.BIOMETRIC_SUCCESS) {
            val reason = when (status) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                    "No fingerprint or screen lock is set up on this phone. HollowSpace stays locked until you add a screen lock or biometric in Android Settings."
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                    "This device has no compatible biometric sensor and no usable screen lock. HollowSpace stays locked for your safety."
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                    "Authentication hardware is temporarily unavailable. Wait a moment and tap Retry."
                BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
                    "A security update is required before authentication can be used. HollowSpace stays locked."
                BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED ->
                    "This device does not support the required lock authentication mode. HollowSpace stays locked."
                else ->
                    "Device authentication is currently unavailable. HollowSpace stays locked until it becomes available."
            }
            viewModel.onAuthUnavailable(reason)
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        isAuthenticatingBiometric = true
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isAuthenticatingBiometric = false
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isAuthenticatingBiometric = false
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        viewModel.onAuthUnavailable(errString.toString().ifBlank { "Authentication failed. Tap Retry to unlock." })
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock HollowSpace")
            .setSubtitle("Confirm your identity to view or switch accounts")
            .setAllowedAuthenticators(authenticators)
            .build()
        runCatching {
            prompt.authenticate(info)
        }.onFailure { err ->
            isAuthenticatingBiometric = false
            viewModel.onAuthUnavailable(err.message ?: "Could not launch authentication prompt.")
        }
    }
}

@Composable
private fun BiometricLockScreen(
    unavailableReason: String?,
    canOpenSecuritySettings: Boolean,
    onUnlockClick: () -> Unit,
    onOpenSecuritySettings: () -> Unit
) {
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedBackdrop(style = visuals.backdropStyle)
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(Radii.xl),
                color = c.surface.copy(alpha = if (visuals.glassCards) 0.84f else 1f),
                border = if (visuals.cardOutlines) BorderStroke(1.dp, c.separator.copy(alpha = 0.5f)) else null,
                modifier = Modifier
                    .widthIn(max = 340.dp)
                    .padding(Spacing.lg)
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(visuals.headerBrush)
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(22.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Lock, null, tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Spacer(Modifier.height(Spacing.md))
                    Text("HollowSpace is locked", style = MaterialTheme.typography.headlineSmall, color = c.labelPrimary)
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        text = unavailableReason ?: "Verify your identity to access your accounts",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (unavailableReason != null) c.warning else c.labelSecondary,
                        modifier = Modifier.testTag("biometric_lock_message")
                    )
                    Spacer(Modifier.height(Spacing.lg))
                    PrimaryButton(
                        text = if (unavailableReason != null) "Retry" else "Unlock",
                        onClick = onUnlockClick,
                        testTag = "biometric_unlock_button"
                    )
                    if (canOpenSecuritySettings) {
                        Spacer(Modifier.height(Spacing.xs))
                        TextButton(
                            onClick = onOpenSecuritySettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Spacing.touchMin)
                                .testTag("open_security_settings_button")
                        ) {
                            Text("Open Security Settings", color = c.accent)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun TwinSpaceAppRoot(viewModel: TwinSpaceViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val appIcons by viewModel.appIcons.collectAsStateWithLifecycle()
    val view = LocalView.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val c = TwinTheme.colors
    val visuals = TwinTheme.visuals
    val reduced = rememberReducedMotion()

    var subRoute by rememberSaveable(stateSaver = SubRouteSaver) { mutableStateOf<SubRoute>(SubRoute.None) }
    var probeReturnRoute by rememberSaveable(stateSaver = SubRouteSaver) { mutableStateOf<SubRoute>(SubRoute.Diagnostics) }
    var showProbeDuringOnboarding by rememberSaveable { mutableStateOf(false) }

    // Sheet states
    var createForApp by remember { mutableStateOf<ManagedAppRecord?>(null) }
    var actionsTarget by remember { mutableStateOf<Pair<ManagedAppRecord, AccountSlot>?>(null) }
    var duplicateTarget by remember { mutableStateOf<Pair<ManagedAppRecord, AccountSlot>?>(null) }
    var resetTarget by remember { mutableStateOf<Pair<ManagedAppRecord, AccountSlot>?>(null) }
    var deleteTarget by remember { mutableStateOf<Pair<ManagedAppRecord, AccountSlot>?>(null) }
    var removeAppTarget by remember { mutableStateOf<ManagedAppRecord?>(null) }
    var privacyTargetPkg by rememberSaveable { mutableStateOf<String?>(null) }
    var errorDialog by remember { mutableStateOf<AppErrorUi?>(null) }

    // SAF encrypted backup export/restore state
    var pendingExportTarget by remember { mutableStateOf<Pair<ManagedAppRecord, AccountSlot>?>(null) }
    var pendingExportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingRestoreUri by remember { mutableStateOf<android.net.Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null && pendingExportTarget != null) {
            pendingExportUri = uri
        } else {
            pendingExportTarget = null
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) pendingRestoreUri = uri
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.Message -> snackbarHostState.showSnackbar(event.text)
                is UiEvent.UndoTrash -> {
                    val res = snackbarHostState.showSnackbar(
                        message = event.text,
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long
                    )
                    if (res == SnackbarResult.ActionPerformed && event.item.slotId.isNotBlank()) {
                        viewModel.restoreTrashItem(event.item)
                    }
                }
                is UiEvent.Error -> errorDialog = event.error
                UiEvent.ConfirmHaptic -> TwinHaptics.confirm(view)
                UiEvent.RejectHaptic -> TwinHaptics.reject(view)
            }
        }
    }

    if (!state.preferencesLoaded) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(c.background),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = c.accent)
        }
        return
    }

    // Show onboarding before first use (allows opening Probe right inside onboarding!).
    if (!state.preferences.onboardingCompleted) {
        if (showProbeDuringOnboarding) {
            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedBackdrop(style = visuals.backdropStyle)
                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) }
                ) { padding ->
                    Box(Modifier.padding(padding)) {
                        ProbeScreen(
                            isProbing = state.isProbing,
                            probeGate = state.probeGate,
                            report = state.probeReport,
                            rebootState = state.rebootState,
                            rebootVerifyReport = state.rebootVerifyReport,
                            onBack = { showProbeDuringOnboarding = false },
                            onRunProbe = viewModel::runCompatibilityProbe,
                            onPrepareReboot = viewModel::prepareRebootProbe,
                            onVerifyReboot = viewModel::verifyRebootProbe,
                            onCleanupReboot = viewModel::cleanupRebootProbe,
                            onCopiedReport = {
                                uiScope.launch { snackbarHostState.showSnackbar("Report copied") }
                            }
                        )
                    }
                }
            }
        } else {
            OnboardingScreen(
                rootGranted = state.rootGranted,
                probeGate = state.probeGate,
                onRequestRoot = viewModel::requestRootAccess,
                onOpenProbe = { showProbeDuringOnboarding = true },
                onFinish = { goToAdd ->
                    viewModel.completeOnboarding()
                    if (goToAdd) subRoute = SubRoute.AddApp
                }
            )
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed silky animated atmospheric backdrop behind all screens
        AnimatedBackdrop(style = visuals.backdropStyle)

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                Box(modifier = Modifier.navigationBarsPadding()) {
                    SnackbarHost(snackbarHostState)
                }
            },
            floatingActionButton = {
                if (subRoute == SubRoute.None) {
                    val fabInteraction = remember { MutableInteractionSource() }
                    ExtendedFloatingActionButton(
                        onClick = { subRoute = SubRoute.AddApp },
                        interactionSource = fabInteraction,
                        shape = RoundedCornerShape(Radii.pill),
                        containerColor = c.accent,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        elevation = FloatingActionButtonDefaults.elevation(
                            defaultElevation = 4.dp,
                            pressedElevation = 1.dp
                        ),
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        text = {
                            Text(
                                text = stringResource(R.string.nav_add_app),
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .heightIn(min = 50.dp)
                            .pressScale(fabInteraction, targetScale = 0.94f)
                            .testTag("home_fab_add")
                    )
                }
            }
        ) { _ ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = Spacing.maxContentWidth)
                        .fillMaxSize()
                ) {
                    SharedTransitionLayout {
                        AnimatedContent(
                            targetState = subRoute,
                            transitionSpec = {
                                if (reduced) {
                                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                } else {
                                    (fadeIn(tween(Motion.FADE_MED_MS)) + scaleIn(
                                        initialScale = 0.98f,
                                        animationSpec = tween(Motion.FADE_MED_MS)
                                    )) togetherWith fadeOut(tween(Motion.FADE_SHORT_MS))
                                }
                            },
                            label = "main_nav"
                        ) { target ->
                            // Home hero header handles status bar insets edge-to-edge;
                            // all sub-screens share uniform status & navigation bar insets.
                            val screenMod = when (target) {
                                SubRoute.None -> Modifier.fillMaxSize()
                                else -> Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                            }
                            Box(modifier = screenMod) {
                                when (target) {
                                    SubRoute.None -> AccountsScreen(
                                        isLoading = state.isInitializing,
                                        rootGranted = state.rootGranted,
                                        legacyComExampleInstalled = state.legacyComExampleInstalled,
                                        probeGate = state.probeGate,
                                        rootServiceError = state.rootServiceError,
                                        recoveryBanner = state.recoveryBanner,
                                        recoveryNeeded = state.recoveryNeeded,
                                        revertedToMainPackages = state.preferences.revertedToMainPackages,
                                        managedApps = state.managedApps,
                                        appIcons = appIcons,
                                        switchProgress = state.switchProgress,
                                        verifiedPulseKey = state.verifiedPulseKey,
                                        sharedTransitionScope = this@SharedTransitionLayout,
                                        animatedContentScope = this@AnimatedContent,
                                        onRequestRoot = viewModel::requestRootAccess,
                                        onRetryBootstrap = viewModel::bootstrap,
                                        onOpenProbe = {
                                            probeReturnRoute = SubRoute.None
                                            subRoute = SubRoute.Probe
                                        },
                                        onDismissRecovery = viewModel::dismissRecoveryBanner,
                                        onDismissRevertedNotice = { viewModel.dismissRevertedToMainNotice() },
                                        onCopyDiagnosticReport = { reportText ->
                                            val cm = view.context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                            cm.setPrimaryClip(android.content.ClipData.newPlainText("HollowSpace Recovery Report", reportText))
                                            uiScope.launch { snackbarHostState.showSnackbar("Diagnostic report copied") }
                                        },
                                        onOpenSettings = { subRoute = SubRoute.Settings },
                                        onAddApp = { subRoute = SubRoute.AddApp },
                                        onQuickAddAccount = { app -> createForApp = app },
                                        onLaunchApp = { app -> viewModel.launchManagedApp(app.packageName) },
                                        onOpenAppDetail = { app -> subRoute = SubRoute.AppDetail(app.packageName) },
                                        onSwitchAccount = { app, slot -> viewModel.switchAccount(app.packageName, slot.id) },
                                        onReturnToMain = { app -> viewModel.returnToMain(app.packageName) },
                                        onOpenAccountActions = { app, slot -> actionsTarget = app to slot }
                                    )
                                    SubRoute.AddApp -> {
                                        AddAppScreen(
                                            installedApps = state.installedApps,
                                            appIcons = appIcons,
                                            showSystemApps = state.preferences.showSystemApps,
                                            canMutate = state.probeGate.canMutateFor(SwitchEngineMode.BIND_MOUNT),
                                            probeBlockReason = state.probeGate.blockReasonFor(SwitchEngineMode.BIND_MOUNT),
                                            onBack = { subRoute = SubRoute.None },
                                            onToggleSystemApps = viewModel::setShowSystemApps,
                                            onRequestIcon = viewModel::requestIcon,
                                            onOpenProbe = {
                                                probeReturnRoute = SubRoute.AddApp
                                                subRoute = SubRoute.Probe
                                            },
                                             onAddApp = { app ->
                                                 viewModel.enrollApp(app.packageName) { ok ->
                                                     if (ok) {
                                                         subRoute = SubRoute.AppDetail(app.packageName)
                                                     }
                                                 }
                                             },
                                             onOpenAppDetail = { pkg -> subRoute = SubRoute.AppDetail(pkg) },
                                             isLoading = state.isLoadingInstalledApps
                                         )
                                     }
                                     SubRoute.Settings -> SettingsScreen(
                                         preferences = state.preferences,
                                         probeGate = state.probeGate,
                                         trashCount = state.trashItems.size,
                                         trashBytes = state.trashTotalBytes,
                                         onBack = { subRoute = SubRoute.None },
                                         onSelectTheme = viewModel::setThemeMode,
                                         onOpenAppearance = { subRoute = SubRoute.Appearance },
                                         onToggleBiometric = { enabled ->
                                             if (enabled) {
                                                 val status = BiometricManager.from(view.context).canAuthenticate(
                                                     BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                                         BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                                 )
                                                 if (status == BiometricManager.BIOMETRIC_SUCCESS) {
                                                     viewModel.setBiometricLock(true)
                                                 } else {
                                                     TwinHaptics.reject(view)
                                                     uiScope.launch {
                                                         snackbarHostState.showSnackbar(
                                                             "Set up a fingerprint or screen lock in Android Settings first."
                                                         )
                                                     }
                                                 }
                                             } else {
                                                 viewModel.setBiometricLock(false)
                                             }
                                         },
                                         onToggleHideInRecents = viewModel::setHideInRecents,
                                         onToggleAutoLaunch = viewModel::setAutoLaunch,
                                         onToggleIsolateExt = viewModel::setIsolateExternal,
                                         onOpenBackups = { subRoute = SubRoute.Backups },
                                         onOpenTrash = { subRoute = SubRoute.Trash },
                                         onOpenDiagnostics = { subRoute = SubRoute.Diagnostics },
                                         onOpenAdvanced = { subRoute = SubRoute.Advanced },
                                         onOpenAbout = { subRoute = SubRoute.About }
                                     )
                                    SubRoute.Appearance -> AppearanceScreen(
                                        preferences = state.preferences,
                                        onBack = { subRoute = SubRoute.Settings },
                                        onSelectThemeMode = viewModel::setThemeMode,
                                        onSelectPreset = viewModel::setThemePreset,
                                        onSelectBackdrop = viewModel::setBackdropStyle,
                                        onToggleDynamicColor = viewModel::setDynamicColor,
                                        onTogglePureBlack = viewModel::setPureBlack,
                                        onToggleGlassCards = viewModel::setGlassCards,
                                        onToggleCardOutlines = viewModel::setCardOutlines,
                                        onToggleFloatingHeader = viewModel::setFloatingHeader
                                    )
                                    is SubRoute.AppDetail -> {
                                        val app = state.managedApps.firstOrNull { it.packageName == target.packageName }
                                        if (app == null) {
                                            LaunchedEffect(Unit) { subRoute = SubRoute.None }
                                        } else {
                                            AppDetailScreen(
                                                app = app,
                                                icon = appIcons[app.packageName],
                                                switchProgress = state.switchProgress,
                                                verifiedPulseKey = state.verifiedPulseKey,
                                                canMutate = state.probeGate.canMutateFor(app.switchMode),
                                                sharedTransitionScope = this@SharedTransitionLayout,
                                                animatedContentScope = this@AnimatedContent,
                                                onBack = { subRoute = SubRoute.None },
                                                onLaunchApp = { viewModel.launchManagedApp(app.packageName) },
                                                onAddAccount = { createForApp = app },
                                                onSwitchAccount = { slot -> viewModel.switchAccount(app.packageName, slot.id) },
                                                onAccountActions = { slot -> actionsTarget = app to slot },
                                                onOpenAdvancedControls = {
                                                    viewModel.loadPrivacyForApp(app)
                                                    privacyTargetPkg = app.packageName
                                                },
                                                onRemoveApp = { removeAppTarget = app },
                                                showRevertedToMainNotice = app.packageName in state.preferences.revertedToMainPackages,
                                                onDismissRevertedNotice = { viewModel.dismissRevertedToMainNotice(app.packageName) },
                                                onReturnToMain = { viewModel.returnToMain(app.packageName) },
                                                probeBlockReason = state.probeGate.blockReasonFor(app.switchMode),
                                                onOpenProbe = {
                                                    probeReturnRoute = target
                                                    subRoute = SubRoute.Probe
                                                }
                                            )
                                        }
                                    }
                                    SubRoute.Trash -> TrashScreen(
                                        items = state.trashItems,
                                        totalBytes = state.trashTotalBytes,
                                        onBack = { subRoute = SubRoute.Settings },
                                        onRestore = viewModel::restoreTrashItem,
                                        onDeleteForever = viewModel::deleteTrashForever,
                                        onEmptyTrash = viewModel::emptyTrash,
                                        canMutate = state.probeGate.canMutateAccounts,
                                        probeBlockReason = state.probeGate.blockReason(),
                                        onOpenProbe = {
                                            probeReturnRoute = SubRoute.Trash
                                            subRoute = SubRoute.Probe
                                        }
                                    )
                                    SubRoute.Backups -> BackupsScreen(
                                        canMutate = state.probeGate.canMutateAccounts,
                                        probeBlockReason = state.probeGate.blockReason(),
                                        onBack = { subRoute = SubRoute.Settings },
                                        onOpenProbe = {
                                            probeReturnRoute = SubRoute.Backups
                                            subRoute = SubRoute.Probe
                                        },
                                        onImportBackup = { restoreLauncher.launch(arrayOf("*/*")) }
                                    )
                                    SubRoute.Diagnostics -> DiagnosticsScreen(
                                        rootGranted = state.rootGranted,
                                        rootProvider = state.rootProvider,
                                        probeGate = state.probeGate,
                                        lastSwitchDurationMs = state.preferences.lastSwitchDurationMs,
                                        logs = state.diagnosticLogs,
                                        recoveryNeeded = state.recoveryNeeded,
                                        onBack = { subRoute = SubRoute.Settings },
                                        onOpenProbe = {
                                            probeReturnRoute = SubRoute.Diagnostics
                                            subRoute = SubRoute.Probe
                                        },
                                        onRunRecovery = viewModel::runManualRecovery,
                                        onClearLogs = viewModel::clearLogs,
                                        onCopiedReport = {
                                            uiScope.launch { snackbarHostState.showSnackbar("Diagnostic report copied") }
                                        },
                                        onCopiedLogs = {
                                            uiScope.launch { snackbarHostState.showSnackbar("Redacted log copied") }
                                        }
                                    )
                                    SubRoute.Probe -> ProbeScreen(
                                        isProbing = state.isProbing,
                                        probeGate = state.probeGate,
                                        report = state.probeReport,
                                        rebootState = state.rebootState,
                                        rebootVerifyReport = state.rebootVerifyReport,
                                        onBack = { subRoute = probeReturnRoute },
                                        onRunProbe = viewModel::runCompatibilityProbe,
                                        onPrepareReboot = viewModel::prepareRebootProbe,
                                        onVerifyReboot = viewModel::verifyRebootProbe,
                                        onCleanupReboot = viewModel::cleanupRebootProbe,
                                        onCopiedReport = {
                                            uiScope.launch { snackbarHostState.showSnackbar("Report copied") }
                                        }
                                    )
                                    SubRoute.Advanced -> AdvancedScreen(
                                        managedApps = state.managedApps,
                                        appIcons = appIcons,
                                        onBack = { subRoute = SubRoute.Settings },
                                        onStopAllManaged = viewModel::stopAllManagedApps,
                                        onOpenAppControls = { app ->
                                            viewModel.loadPrivacyForApp(app)
                                            privacyTargetPkg = app.packageName
                                        }
                                    )
                                    SubRoute.About -> AboutLimitsScreen(onBack = { subRoute = SubRoute.Settings })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Sheets & Dialogs ----

    createForApp?.let { app ->
        CreateAccountSheet(
            appLabel = app.label,
            externalIsolationAvailable = state.probeGate.canIsolateExternalFor(app.switchMode),
            defaultIncludeExternal = app.includeExternalByDefault,
            existingColorKeys = app.slots.map { it.colorKey }.toSet(),
            onDismiss = { createForApp = null },
            onCreate = { name, color, ext ->
                createForApp = null
                viewModel.createFreshAccount(app.packageName, name, color, ext)
            }
        )
    }

    actionsTarget?.let { (app, slot) ->
        AccountActionsSheet(
            appLabel = app.label,
            slot = slot,
            isActive = slot.id == app.activeSlotId,
            canMutate = state.probeGate.canMutateFor(app.switchMode),
            canDelete = slot.id != app.activeSlotId &&
                !(app.switchMode == SwitchEngineMode.BIND_MOUNT && slot.id == "main"),
            onDismiss = { actionsTarget = null },
            onUpdateAppearance = { name, color ->
                viewModel.updateAccountAppearance(app.packageName, slot.id, name, color)
            },
            onDuplicate = { duplicateTarget = app to slot },
            onExportBackup = {
                pendingExportTarget = app to slot
                val safeLabel = "${app.label}_${slot.name}".replace(Regex("[^a-zA-Z0-9_-]"), "_")
                exportLauncher.launch("${safeLabel}.tsbk")
            },
            onAddShortcut = {
                val pinned = ShortcutHelper.pinAccountShortcut(view.context, app.packageName, app.label, slot)
                uiScope.launch {
                    snackbarHostState.showSnackbar(
                        if (pinned) "Shortcut requested for ${slot.name}"
                        else "Your launcher does not support pinned shortcuts"
                    )
                }
            },
            onReset = { resetTarget = app to slot },
            onDelete = { deleteTarget = app to slot },
            onOpenProbe = {
                probeReturnRoute = subRoute
                subRoute = SubRoute.Probe
            }
        )
    }

    duplicateTarget?.let { (app, slot) ->
        CreateAccountSheet(
            appLabel = app.label,
            externalIsolationAvailable = state.probeGate.canIsolateExternalFor(app.switchMode),
            defaultIncludeExternal = slot.includeExternal,
            title = "Duplicate account",
            subtitle = "Copies ${slot.name}'s data into a new account slot for ${app.label}.",
            submitLabel = "Duplicate account",
            initialName = "${slot.name} copy".take(28),
            existingColorKeys = app.slots.map { it.colorKey }.toSet(),
            onDismiss = { duplicateTarget = null },
            onCreate = { name, color, ext ->
                duplicateTarget = null
                viewModel.duplicateAccount(app.packageName, slot.id, name, color, ext)
            }
        )
    }

    resetTarget?.let { (app, slot) ->
        ConfirmSheet(
            title = "Reset ${slot.name}?",
            body = "Moves ${slot.name}'s app data to Trash for 7 days and creates a fresh empty folder. Shared keystore keys are preserved.",
            confirmLabel = "Reset account",
            destructive = true,
            onDismiss = { resetTarget = null },
            onConfirm = { viewModel.resetAccount(app.packageName, slot.id) }
        )
    }

    deleteTarget?.let { (app, slot) ->
        ConfirmSheet(
            title = "Move ${slot.name} to Trash?",
            body = "You can undo this from Trash for the next 7 days.",
            confirmLabel = "Move to Trash",
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = { viewModel.deleteParkedAccount(app.packageName, slot.id) }
        )
    }

    removeAppTarget?.let { app ->
        RemoveAppSheet(
            app = app,
            onDismiss = { removeAppTarget = null },
            onConfirmRemove = { keepId ->
                removeAppTarget = null
                viewModel.removeAppKeepAccount(app.packageName, keepId) {
                    subRoute = SubRoute.None
                }
            }
        )
    }

    privacyTargetPkg?.let { pkg ->
        val app = state.managedApps.firstOrNull { it.packageName == pkg }
        if (app == null) {
            privacyTargetPkg = null
        } else {
            val privacy = state.privacyMap[app.packageName]
                ?: com.example.viewmodel.AppPrivacyUi(app.packageName, isNetBlocked = app.isNetBlocked)
            AppPrivacySheet(
                app = app,
                privacy = privacy,
                onDismiss = { privacyTargetPkg = null },
                onToggleFreeze = { viewModel.toggleFreeze(app) },
                onForceStop = { viewModel.forceStopApp(app.packageName) },
                onClearCache = { viewModel.clearAppCache(app.packageName) },
                onToggleNetwork = { blocked -> viewModel.toggleNetworkBlock(app, blocked) },
                onSetAppOp = { op, restricted -> viewModel.setAppOp(app.packageName, op, restricted) }
            )
        }
    }

    if (pendingExportUri != null && pendingExportTarget != null) {
        val (app, slot) = pendingExportTarget!!
        val uri = pendingExportUri!!
        PasswordSheet(
            title = "Encrypt backup",
            description = "Protect ${app.label} · ${slot.name}. This password cannot be recovered if lost.",
            actionLabel = "Export backup",
            requireConfirm = true,
            onDismiss = { pendingExportUri = null; pendingExportTarget = null },
            onSubmit = { chars ->
                pendingExportUri = null
                pendingExportTarget = null
                viewModel.exportEncryptedBackup(app.packageName, slot.id, chars, uri)
            }
        )
    }

    pendingRestoreUri?.let { uri ->
        PasswordSheet(
            title = "Restore backup",
            description = "Enter the backup password. Restored data always goes into a brand-new account.",
            actionLabel = "Restore",
            onDismiss = { pendingRestoreUri = null },
            onSubmit = { chars ->
                pendingRestoreUri = null
                viewModel.restoreEncryptedBackup(chars, uri)
            }
        )
    }

    state.activeTaskProgress?.let { progress ->
        Dialog(onDismissRequest = {}) {
            Surface(
                shape = RoundedCornerShape(Radii.xl),
                color = c.surface,
                border = BorderStroke(1.dp, c.separator.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(Spacing.lg)) {
                    Text(progress.label, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
                    Spacer(Modifier.height(Spacing.sm))
                    val frac = progress.fraction
                    if (frac != null) {
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth(), color = c.accent)
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            "${(frac * 100).toInt()}% · ${progress.processedFiles}/${progress.totalFiles} files",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelSecondary
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.accent)
                    }
                    if (state.isTaskCancellable) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = viewModel::cancelActiveTask,
                                modifier = Modifier.heightIn(min = Spacing.touchMin)
                            ) {
                                Text("Cancel", color = c.danger)
                            }
                        }
                    }
                }
            }
        }
    }

    errorDialog?.let { err ->
        val diag = err.diagnosticReport
        if (!diag.isNullOrBlank()) {
            Dialog(onDismissRequest = { errorDialog = null }) {
                Surface(
                    shape = RoundedCornerShape(Radii.xl),
                    color = c.surface,
                    border = BorderStroke(1.dp, c.danger.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(Spacing.lg)
                    ) {
                        Text(err.title, style = MaterialTheme.typography.titleLarge, color = c.danger)
                        Spacer(Modifier.height(Spacing.xs))
                        Text("${err.detail}\n\n${err.nextStep}", style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                        Spacer(Modifier.height(Spacing.sm))
                        Surface(
                            shape = RoundedCornerShape(Radii.md),
                            color = c.surfaceSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                        ) {
                            androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.padding(Spacing.sm)) {
                                item {
                                    Text(
                                        text = diag,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = com.example.ui.theme.TwinMonoFamily),
                                        color = c.labelPrimary,
                                        modifier = Modifier.testTag("recovery_diagnostic_report_dialog")
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(Spacing.md))
                        PrimaryButton(
                            text = "Copy diagnostic report",
                            onClick = {
                                val cm = view.context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("HollowSpace Recovery Report", diag))
                                uiScope.launch { snackbarHostState.showSnackbar("Diagnostic report copied") }
                            },
                            testTag = "copy_recovery_report_button"
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        TextButton(
                            onClick = { errorDialog = null },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Spacing.touchMin)
                        ) {
                            Text("Got it", color = c.labelSecondary)
                        }
                    }
                }
            }
        } else {
            ConfirmSheet(
                title = err.title,
                body = "${err.detail}\n\n${err.nextStep}",
                confirmLabel = "Got it",
                destructive = false,
                onDismiss = { errorDialog = null },
                onConfirm = { errorDialog = null }
            )
        }
    }
}
