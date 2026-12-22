package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.AppInspectorSheet
import com.example.ui.components.CreateSpaceSheet
import com.example.ui.components.PillTabBar
import com.example.ui.components.PillTabItem
import com.example.ui.screens.AppearanceScreen
import com.example.ui.screens.ClonerScreen
import com.example.ui.screens.EngineScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SpacesScreen
import com.example.ui.theme.AnimatedBackdrop
import com.example.ui.theme.RootSpaceTheme
import com.example.viewmodel.RootSpaceViewModel
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private enum class AppScreen {
    HOME,
    APPEARANCE,
    SETTINGS
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TwinSpaceApp()
        }
    }
}

@Composable
fun TwinSpaceApp(viewModel: RootSpaceViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val commandLog by viewModel.commandLog.collectAsStateWithLifecycle()

    var currentScreen by rememberSaveable { mutableStateOf(AppScreen.HOME) }
    var showCreateSpaceSheet by remember { mutableStateOf(false) }
    var apkTargetSpaceId by remember { mutableStateOf<Int?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })

    // Clean 3-tab floating pill dock: Spaces · Add · Root
    val tabs = remember {
        listOf(
            PillTabItem("Spaces", Icons.Rounded.Layers, "nav_spaces"),
            PillTabItem("Add", Icons.Rounded.AddCircle, "nav_cloner"),
            PillTabItem("Root", Icons.Rounded.Terminal, "nav_engine")
        )
    }

    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetId = apkTargetSpaceId
        apkTargetSpaceId = null
        if (uri != null && targetId != null) {
            viewModel.installExternalApk(uri, targetId)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    BackHandler(enabled = currentScreen != AppScreen.HOME) {
        currentScreen = AppScreen.HOME
    }

    BackHandler(enabled = currentScreen == AppScreen.HOME && pagerState.currentPage != 0) {
        coroutineScope.launch {
            pagerState.animateScrollToPage(0, animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
        }
    }

    RootSpaceTheme(preferences = preferences) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavRail = maxWidth >= 700.dp

                AnimatedBackdrop()

                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        val forward = targetState.ordinal > initialState.ordinal
                        val enter = slideInHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { w ->
                            if (forward) w / 4 else -w / 4
                        } + fadeIn(tween(220))
                        val exit = slideOutHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { w ->
                            if (forward) -w / 6 else w / 6
                        } + fadeOut(tween(160))
                        enter togetherWith exit
                    },
                    label = "twinspace_screen"
                ) { screen ->
                    when (screen) {
                        AppScreen.HOME -> {
                            val pagerContent: @Composable (Modifier) -> Unit = { mod ->
                                Box(
                                    modifier = mod,
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    HorizontalPager(
                                        state = pagerState,
                                        beyondViewportPageCount = 1,
                                        key = { it },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .widthIn(max = 760.dp)
                                    ) { page ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .graphicsLayer {
                                                    val offset = pagerState.getOffsetDistanceInPages(page).absoluteValue.coerceIn(0f, 1f)
                                                    alpha = lerp(1f, 0.35f, offset)
                                                    val scale = lerp(1f, 0.94f, offset)
                                                    scaleX = scale
                                                    scaleY = scale
                                                }
                                        ) {
                                            when (page) {
                                                0 -> SpacesScreen(
                                                    uiState = uiState,
                                                    getAppIcon = viewModel::getAppIcon,
                                                    onOpenAppearance = { currentScreen = AppScreen.APPEARANCE },
                                                    onOpenSettings = { currentScreen = AppScreen.SETTINGS },
                                                    onRefresh = viewModel::refreshAll,
                                                    onSelectSpace = viewModel::selectSpace,
                                                    onOpenCreateSpace = { showCreateSpaceSheet = true },
                                                    onRenameSpace = viewModel::setSpaceNickname,
                                                    onToggleVaultLock = viewModel::toggleVaultLock,
                                                    onTrimSpaceBloat = viewModel::trimSpaceBloat,
                                                    onRestorePlayStore = viewModel::restorePlayStoreInSpace,
                                                    onDeleteSpace = viewModel::deleteSpace,
                                                    onFreezeMarked = viewModel::freezeMarkedInSpace,
                                                    onCleanRam = viewModel::cleanRamInSpace,
                                                    onPickApkForSpace = { spaceId ->
                                                        apkTargetSpaceId = spaceId
                                                        apkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                                                    },
                                                    onOpenClonerForSpace = { spaceId ->
                                                        viewModel.selectClonerTargetSpace(spaceId)
                                                        coroutineScope.launch {
                                                            pagerState.animateScrollToPage(1, animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                                                        }
                                                    },
                                                    onLaunchApp = viewModel::launchApp,
                                                    onInspectApp = viewModel::inspectApp
                                                )

                                                1 -> ClonerScreen(
                                                    uiState = uiState,
                                                    showSystemApps = preferences.showSystemApps,
                                                    getAppIcon = viewModel::getAppIcon,
                                                    onQueryChange = viewModel::updateClonerQuery,
                                                    onSelectTargetSpace = viewModel::selectClonerTargetSpace,
                                                    onCreateSpaceClick = { showCreateSpaceSheet = true },
                                                    onToggleShowSystem = viewModel::setShowSystemApps,
                                                    onToggleBatchPackage = viewModel::toggleBatchPackage,
                                                    onClearSelection = viewModel::clearBatchSelection,
                                                    onBatchClone = { pkgs, targetId ->
                                                        viewModel.cloneSingleOrBatch(pkgs, targetId)
                                                        coroutineScope.launch {
                                                            pagerState.animateScrollToPage(0, animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                                                        }
                                                    },
                                                    onPickApk = { spaceId ->
                                                        apkTargetSpaceId = spaceId
                                                        apkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                                                    }
                                                )

                                                else -> EngineScreen(
                                                    uiState = uiState,
                                                    commandLog = commandLog,
                                                    onRecheckRoot = viewModel::refreshAll,
                                                    onInstallModule = viewModel::installUnlockModule,
                                                    onRemoveModule = viewModel::removeUnlockModule,
                                                    onTrimAllBloat = viewModel::trimAllSpacesBloat,
                                                    onVaultLockAll = viewModel::vaultLockAllSpaces,
                                                    onCleanRamAll = viewModel::cleanRamAllSpaces,
                                                    onBoostMaxUsers = viewModel::boostMaxUsers,
                                                    onClearLog = viewModel::clearCommandLog,
                                                    onNotify = { text ->
                                                        coroutineScope.launch { snackbarHostState.showSnackbar(text) }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (useNavRail) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    NavigationRail(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.8f),
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .statusBarsPadding()
                                    ) {
                                        Spacer(Modifier.size(16.dp))
                                        tabs.forEachIndexed { idx, tab ->
                                            NavigationRailItem(
                                                selected = pagerState.targetPage == idx,
                                                onClick = {
                                                    coroutineScope.launch {
                                                        pagerState.animateScrollToPage(
                                                            idx,
                                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                                        )
                                                    }
                                                },
                                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                                label = { Text(tab.label) },
                                                modifier = Modifier.testTag(tab.tag)
                                            )
                                        }
                                    }
                                    pagerContent(Modifier.weight(1f).fillMaxHeight())
                                }
                            } else {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    pagerContent(Modifier.weight(1f))
                                    PillTabBar(
                                        tabs = tabs,
                                        selected = pagerState.targetPage,
                                        onSelect = { idx ->
                                            coroutineScope.launch {
                                                pagerState.animateScrollToPage(
                                                    idx,
                                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        AppScreen.APPEARANCE -> AppearanceScreen(
                            preferences = preferences,
                            onBack = { currentScreen = AppScreen.HOME },
                            onSelectPreset = viewModel::setThemePreset,
                            onSelectMode = viewModel::setThemeMode,
                            onSelectBgAnimation = viewModel::setBgAnimation,
                            onSelectHeaderStyle = viewModel::setHeaderStyle,
                            onGlassCardsChange = viewModel::setGlassCards,
                            onCardOutlinesChange = viewModel::setCardOutlines,
                            onPureBlackChange = viewModel::setPureBlack
                        )

                        AppScreen.SETTINGS -> SettingsScreen(
                            preferences = preferences,
                            spaces = uiState.spaces,
                            onBack = { currentScreen = AppScreen.HOME },
                            onOpenAppearance = { currentScreen = AppScreen.APPEARANCE },
                            onAutoTrimChange = viewModel::setAutoTrimBloat,
                            onHideEssentialIconsChange = viewModel::setHideEssentialIcons,
                            onShowSystemChange = viewModel::setShowSystemApps,
                            onRenameSpace = viewModel::setSpaceNickname
                        )
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (currentScreen == AppScreen.HOME && !useNavRail) 76.dp else 16.dp)
                )

                AnimatedVisibility(
                    visible = uiState.isBusy,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 8.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = uiState.busyMessage ?: "Running root action…",
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                        }
                    }
                }
            }

            if (showCreateSpaceSheet) {
                CreateSpaceSheet(
                    quotas = uiState.profileQuotas,
                    defaultAutoTrim = preferences.autoTrimBloat,
                    defaultHideEssentialIcons = preferences.hideEssentialIcons,
                    suggestedName = "Space ${uiState.spaces.size + 1}",
                    onDismiss = { showCreateSpaceSheet = false },
                    onConfirm = { name, mode, autoTrim, hideIcons ->
                        showCreateSpaceSheet = false
                        viewModel.createSpace(name, mode, autoTrim, hideIcons)
                    }
                )
            }

            uiState.inspectedApp?.let { inspected ->
                val spaceLabel = uiState.spaces.firstOrNull { it.userId == inspected.userId }?.displayName
                    ?: "Space #${inspected.userId}"
                val appBackups = remember(uiState.snapshots, inspected.packageName) {
                    uiState.snapshots.filter { it.packageName == inspected.packageName }
                }
                AppInspectorSheet(
                    app = inspected,
                    spaceName = spaceLabel,
                    icon = viewModel.getAppIcon(inspected.packageName),
                    isolation = uiState.inspectedIsolation,
                    appSnapshots = appBackups,
                    isLoadingIsolation = uiState.isLoadingIsolation,
                    isRootGranted = uiState.environment.isRootGranted,
                    onDismiss = viewModel::dismissInspector,
                    onLaunch = { viewModel.launchApp(inspected) },
                    onToggleFreeze = { viewModel.toggleFreeze(inspected) },
                    onForceStop = { viewModel.forceStopApp(inspected) },
                    onClearCache = { viewModel.clearAppCache(inspected) },
                    onClearData = { viewModel.clearAppData(inspected) },
                    onBackupData = { viewModel.createSnapshot(inspected) },
                    onRestoreSnapshot = { snap -> viewModel.restoreSnapshot(snap, inspected.userId) },
                    onDeleteSnapshot = viewModel::deleteSnapshot,
                    onUninstall = { viewModel.uninstallFromSpace(inspected) },
                    onToggleNetwork = { viewModel.setNetworkBlocked(inspected, it) },
                    onToggleNotifMute = { viewModel.setNotificationMuted(inspected, it) },
                    onToggleBgRestrict = { viewModel.setBackgroundRestricted(inspected, it) },
                    onToggleClipboard = { viewModel.setClipboardBlocked(inspected, it) },
                    onToggleAutoFreezeMark = { viewModel.toggleAutoFreezeMark(inspected, it) }
                )
            }
        }
    }
}
