package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.PaddingValues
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
import com.example.ui.components.AppPrivacySheet
import com.example.ui.components.CreateContainerSheet
import com.example.ui.components.PillTabBar
import com.example.ui.components.PillTabItem
import com.example.ui.components.SlotActionsSheet
import com.example.ui.screens.AddAppScreen
import com.example.ui.screens.AppearanceScreen
import com.example.ui.screens.ContainersScreen
import com.example.ui.screens.EngineScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AnimatedBackdrop
import com.example.ui.theme.RootSpaceTheme
import com.example.viewmodel.TwinSpaceViewModel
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
fun TwinSpaceApp(viewModel: TwinSpaceViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val commandLog by viewModel.commandLog.collectAsStateWithLifecycle()

    var currentScreen by rememberSaveable { mutableStateOf(AppScreen.HOME) }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 3 })

    // Clean 3-tab floating pill dock: Apps · Add App · Root
    val tabs = remember {
        listOf(
            PillTabItem("Apps", Icons.Rounded.Layers, "nav_containers"),
            PillTabItem("Add App", Icons.Rounded.AddCircle, "nav_add_app"),
            PillTabItem("Root", Icons.Rounded.Terminal, "nav_root")
        )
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
            pagerState.animateScrollToPage(
                0,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    RootSpaceTheme(preferences = preferences) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavRail = maxWidth >= 700.dp
                val bottomInset = PaddingValues(bottom = if (useNavRail) 16.dp else 0.dp)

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
                                                    val offset = pagerState.getOffsetDistanceInPages(page)
                                                        .absoluteValue.coerceIn(0f, 1f)
                                                    alpha = lerp(1f, 0.35f, offset)
                                                    val scale = lerp(1f, 0.94f, offset)
                                                    scaleX = scale
                                                    scaleY = scale
                                                }
                                        ) {
                                            when (page) {
                                                0 -> ContainersScreen(
                                                    uiState = uiState,
                                                    bottomBarInset = bottomInset,
                                                    getAppIcon = viewModel::getAppIcon,
                                                    onOpenAppearance = { currentScreen = AppScreen.APPEARANCE },
                                                    onOpenSettings = { currentScreen = AppScreen.SETTINGS },
                                                    onRequestRoot = viewModel::refreshAll,
                                                    onNavigateToAddApp = {
                                                        coroutineScope.launch {
                                                            pagerState.animateScrollToPage(
                                                                1,
                                                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                                            )
                                                        }
                                                    },
                                                    onAddSlot = viewModel::openCreateSlotSheet,
                                                    onOpenApp = viewModel::launchApp,
                                                    onSwitchSlot = { app, slot ->
                                                        viewModel.switchToSlot(app, slot, launchOverride = true)
                                                    },
                                                    onInspectSlot = viewModel::inspectSlot,
                                                    onInspectAppPrivacy = viewModel::inspectAppPrivacy
                                                )

                                                1 -> AddAppScreen(
                                                    uiState = uiState,
                                                    showSystemApps = preferences.showSystemApps,
                                                    bottomBarInset = bottomInset,
                                                    getAppIcon = viewModel::getAppIcon,
                                                    onQueryChange = viewModel::updateAddQuery,
                                                    onToggleShowSystem = viewModel::setShowSystemApps,
                                                    onEnrollApp = { hostApp ->
                                                        viewModel.enrollHostApp(hostApp, openNewSlotSheet = true)
                                                        coroutineScope.launch {
                                                            pagerState.animateScrollToPage(
                                                                0,
                                                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                                            )
                                                        }
                                                    },
                                                    onAddSlotForManaged = { managed ->
                                                        viewModel.openCreateSlotSheet(managed)
                                                        coroutineScope.launch {
                                                            pagerState.animateScrollToPage(
                                                                0,
                                                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                                            )
                                                        }
                                                    }
                                                )

                                                else -> EngineScreen(
                                                    uiState = uiState,
                                                    commandLog = commandLog,
                                                    bottomBarInset = bottomInset,
                                                    onRefresh = viewModel::refreshAll,
                                                    onStopAllManaged = viewModel::stopAllManagedApps,
                                                    onVerifyVault = viewModel::verifyVault,
                                                    onClearLog = viewModel::clearCommandLog,
                                                    onCopiedLog = {
                                                        coroutineScope.launch {
                                                            snackbarHostState.showSnackbar("Audit log copied")
                                                        }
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
                                Box(modifier = Modifier.fillMaxSize()) {
                                    pagerContent(Modifier.fillMaxSize())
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
                                        },
                                        modifier = Modifier.align(Alignment.BottomCenter)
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
                            onBack = { currentScreen = AppScreen.HOME },
                            onOpenAppearance = { currentScreen = AppScreen.APPEARANCE },
                            onAutoLaunchChange = viewModel::setAutoLaunchOnSwitch,
                            onIsolateExternalChange = viewModel::setIsolateExternalByDefault,
                            onShowSystemAppsChange = viewModel::setShowSystemApps
                        )
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (currentScreen == AppScreen.HOME && !useNavRail) 78.dp else 16.dp)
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

            // Create Container Sheet
            uiState.creatingSlotForApp?.let { targetApp ->
                CreateContainerSheet(
                    app = targetApp,
                    icon = viewModel.getAppIcon(targetApp.packageName),
                    defaultIsolateExternal = preferences.isolateExternalByDefault,
                    onDismiss = viewModel::dismissCreateSlotSheet,
                    onCreate = { slotName, cloneActive, includeExternal, switchNow ->
                        viewModel.createSlot(
                            app = targetApp,
                            slotName = slotName,
                            cloneActiveData = cloneActive,
                            includeExternal = includeExternal,
                            switchImmediately = switchNow
                        )
                    }
                )
            }

            // Slot Actions Sheet
            uiState.inspectedSlotPair?.let { (app, slot) ->
                SlotActionsSheet(
                    app = app,
                    slot = slot,
                    icon = viewModel.getAppIcon(app.packageName),
                    backups = uiState.backups,
                    onDismiss = viewModel::dismissSlotInspector,
                    onOpen = { viewModel.launchApp(app) },
                    onSwitch = { viewModel.switchToSlot(app, slot) },
                    onRename = { newName -> viewModel.renameSlot(app, slot, newName) },
                    onBackup = { viewModel.backupSlot(app, slot) },
                    onDeleteBackup = viewModel::deleteBackup,
                    onReset = { viewModel.resetSlot(app, slot) },
                    onDelete = { viewModel.deleteSlot(app, slot) }
                )
            }

            // App Privacy & Controls Sheet
            uiState.inspectedApp?.let { inspected ->
                AppPrivacySheet(
                    app = inspected,
                    icon = viewModel.getAppIcon(inspected.packageName),
                    isolation = uiState.inspectedIsolation,
                    isLoadingIsolation = uiState.isLoadingIsolation,
                    onDismiss = viewModel::dismissAppPrivacy,
                    onLaunch = { viewModel.launchApp(inspected) },
                    onToggleFreeze = { viewModel.toggleFreezeApp(inspected) },
                    onForceStop = { viewModel.forceStopApp(inspected) },
                    onClearCache = { viewModel.clearAppCache(inspected) },
                    onSetNetworkBlocked = { viewModel.setNetworkBlocked(inspected, it) },
                    onSetNotificationMuted = { viewModel.setNotificationMuted(inspected, it) },
                    onSetBackgroundRestricted = { viewModel.setBackgroundRestricted(inspected, it) },
                    onSetClipboardBlocked = { viewModel.setClipboardBlocked(inspected, it) },
                    onUnenroll = { viewModel.unenrollApp(inspected) }
                )
            }
        }
    }
}
