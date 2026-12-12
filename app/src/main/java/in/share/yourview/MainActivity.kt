package `in`.share.yourview

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import `in`.share.yourview.data.AppThemeMode
import `in`.share.yourview.ui.HelpAndLegalSheet
import `in`.share.yourview.ui.LegalTab
import `in`.share.yourview.ui.QrScannerScreen
import `in`.share.yourview.ui.SendToDesktopScreen
import `in`.share.yourview.ui.ShareReviewBottomSheet
import `in`.share.yourview.ui.UpdateAvailableDialog
import `in`.share.yourview.ui.WelcomeScreen
import `in`.share.yourview.ui.WhatsAppBlobBottomSheet
import `in`.share.yourview.ui.WhatsAppChatSelectSheet
import `in`.share.yourview.ui.WhatsAppWebWorkspaceScreen
import `in`.share.yourview.ui.theme.Share2YVTheme
import `in`.share.yourview.ui.theme.YvTheme
import kotlinx.serialization.Serializable

@Serializable
data object SendToDesktopRoute

@Serializable
data object WhatsAppWebRoute

@Serializable
data object QrScannerRoute

class MainActivity : ComponentActivity() {

    private val shareViewModel: ShareViewModel by viewModels()

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        shareViewModel.handleUpdateNotificationIntent(intent)

        setContent {
            val windowSize = calculateWindowSizeClass(this)
            val uiState by shareViewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = when (uiState.themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }

            SideEffect {
                val barStyle = if (isDarkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            Share2YVTheme(darkTheme = isDarkTheme) {
                Share2YVAppShell(
                    viewModel = shareViewModel,
                    isDarkTheme = isDarkTheme,
                    useNavRail = windowSize.widthSizeClass != WindowWidthSizeClass.Compact
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shareViewModel.handleUpdateNotificationIntent(intent)
    }
}

@Composable
private fun Share2YVAppShell(
    viewModel: ShareViewModel,
    isDarkTheme: Boolean,
    useNavRail: Boolean
) {
    val colors = YvTheme.colors
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val context = LocalContext.current
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    var showWelcome by rememberSaveable { mutableStateOf(true) }
    var activeLegalTab by rememberSaveable { mutableStateOf<LegalTab?>(null) }

    val whatsAppSessionPool = viewModel.whatsAppSessionPool
    var hasVisitedWhatsApp by rememberSaveable { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    whatsAppSessionPool.resumeActive()
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    whatsAppSessionPool.persistAllSessions()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Dismiss welcome screen immediately if a share review batch or update intent is active
    LaunchedEffect(uiState.stagedBatch) {
        if (uiState.stagedBatch != null) {
            showWelcome = false
        }
    }

    // Request notification permission only after welcome completes so onboarding stays calm
    LaunchedEffect(showWelcome) {
        if (!showWelcome &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSnackbar()
    }

    val isScannerOpen = currentDestination?.hasRoute<QrScannerRoute>() == true
    val onSendSelected = currentDestination?.hasRoute<SendToDesktopRoute>() == true
    val onWhatsAppSelected = currentDestination?.hasRoute<WhatsAppWebRoute>() == true
    val activeWaSlot = whatsAppSessionPool.selectedAccount
    val inWhatsAppSubPage = onWhatsAppSelected &&
        whatsAppSessionPool.autoFitScreen &&
        whatsAppSessionPool.hasOpenChatStates[activeWaSlot] == true &&
        whatsAppSessionPool.showingChatListStates[activeWaSlot] != true
    LaunchedEffect(onWhatsAppSelected) {
        if (onWhatsAppSelected) {
            hasVisitedWhatsApp = true
        }
    }

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = colors.floatingTrayBg,
                        contentColor = colors.floatingTrayInk,
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            },
            bottomBar = {
                if (!showWelcome && !useNavRail && !isScannerOpen && !isImeVisible && !inWhatsAppSubPage) {
                    Column {
                        HorizontalDivider(color = colors.border, thickness = 1.dp)
                        NavigationBar(
                            containerColor = colors.surface,
                            tonalElevation = 0.dp
                        ) {
                            NavigationBarItem(
                                selected = onSendSelected,
                                onClick = { navigateTopLevel(SendToDesktopRoute) },
                                modifier = Modifier.testTag("nav_send_to_desktop"),
                                icon = {
                                    Icon(
                                        imageVector = if (onSendSelected) Icons.Filled.CloudUpload else Icons.Outlined.CloudUpload,
                                        contentDescription = null
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_send_to_desktop)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = colors.primaryDark,
                                    selectedTextColor = colors.primaryDark,
                                    indicatorColor = colors.softAccent,
                                    unselectedIconColor = colors.muted,
                                    unselectedTextColor = colors.muted
                                )
                            )
                            NavigationBarItem(
                                selected = onWhatsAppSelected,
                                onClick = { navigateTopLevel(WhatsAppWebRoute) },
                                modifier = Modifier.testTag("nav_whatsapp_web"),
                                icon = {
                                    Icon(
                                        imageVector = if (onWhatsAppSelected) Icons.Filled.Forum else Icons.Outlined.Forum,
                                        contentDescription = null
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_whatsapp_web)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = colors.primaryDark,
                                    selectedTextColor = colors.primaryDark,
                                    indicatorColor = colors.softAccent,
                                    unselectedIconColor = colors.muted,
                                    unselectedTextColor = colors.muted
                                )
                            )
                            if (onWhatsAppSelected) {
                                val toolsVisible = !whatsAppSessionPool.isHeaderSkipped
                                NavigationBarItem(
                                    selected = toolsVisible,
                                    onClick = {
                                        whatsAppSessionPool.isHeaderSkipped = !whatsAppSessionPool.isHeaderSkipped
                                    },
                                    modifier = Modifier.testTag("nav_whatsapp_tools"),
                                    icon = {
                                        Icon(
                                            imageVector = if (toolsVisible) Icons.Filled.Tune else Icons.Outlined.Tune,
                                            contentDescription = null
                                        )
                                    },
                                    label = { Text(stringResource(R.string.wa_tools_nav)) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colors.primaryDark,
                                        selectedTextColor = colors.primaryDark,
                                        indicatorColor = colors.softAccent,
                                        unselectedIconColor = colors.muted,
                                        unselectedTextColor = colors.muted
                                    )
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (!showWelcome && useNavRail && !isScannerOpen) {
                    NavigationRail(
                        containerColor = colors.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Image(
                            painter = painterResource(id = R.drawable.ic_yv_logo),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        NavigationRailItem(
                            selected = onSendSelected,
                            onClick = { navigateTopLevel(SendToDesktopRoute) },
                            modifier = Modifier.testTag("rail_send_to_desktop"),
                            icon = {
                                Icon(
                                    imageVector = if (onSendSelected) Icons.Filled.CloudUpload else Icons.Outlined.CloudUpload,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_send_to_desktop)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = colors.primaryDark,
                                selectedTextColor = colors.primaryDark,
                                indicatorColor = colors.softAccent,
                                unselectedIconColor = colors.muted,
                                unselectedTextColor = colors.muted
                            )
                        )
                        NavigationRailItem(
                            selected = onWhatsAppSelected,
                            onClick = { navigateTopLevel(WhatsAppWebRoute) },
                            modifier = Modifier.testTag("rail_whatsapp_web"),
                            icon = {
                                Icon(
                                    imageVector = if (onWhatsAppSelected) Icons.Filled.Forum else Icons.Outlined.Forum,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_whatsapp_web)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = colors.primaryDark,
                                selectedTextColor = colors.primaryDark,
                                indicatorColor = colors.softAccent,
                                unselectedIconColor = colors.muted,
                                unselectedTextColor = colors.muted
                            )
                        )
                    }
                    VerticalDivider(color = colors.border, thickness = 1.dp)
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (hasVisitedWhatsApp || onWhatsAppSelected) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (onWhatsAppSelected) 2f else 0f)
                        ) {
                            WhatsAppWebWorkspaceScreen(
                                sessionPool = whatsAppSessionPool,
                                activePin = uiState.activePin,
                                stagedCaptureCount = uiState.whatsAppCapturedItems.size,
                                isVisibleTab = onWhatsAppSelected,
                                isDarkTheme = isDarkTheme,
                                onOpenCaptureBatchSheet = viewModel::openWhatsAppCaptureSheet,
                                onChatItemsScanned = viewModel::onWhatsAppChatItemsScanned,
                                onBlobCaptured = viewModel::onWhatsAppBlobCaptured,
                                onError = viewModel::showSnackbar
                            )
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = SendToDesktopRoute,
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (onWhatsAppSelected) 0f else 1f)
                    ) {
                        composable<SendToDesktopRoute> {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background
                            ) {
                                SendToDesktopScreen(
                                    uiState = uiState,
                                    onPinInputChanged = viewModel::onPinInputChanged,
                                    onPairPinClicked = viewModel::pairWithEnteredPin,
                                    onUnpairPinClicked = viewModel::unpairPin,
                                    onRecentPinClicked = viewModel::pairPin,
                                    onRefreshHeartbeat = viewModel::refreshHeartbeat,
                                    onCheckForUpdates = { viewModel.checkForAppUpdate(userInitiated = true) },
                                    onToggleDarkMode = { viewModel.toggleDarkMode(isDarkTheme) },
                                    onOpenHelpLegal = { tab -> activeLegalTab = tab },
                                    onOpenQrScanner = { navController.navigate(QrScannerRoute) },
                                    onFilesPicked = viewModel::stagePickedUris,
                                    onSendClipboardText = viewModel::sendClipboardText,
                                    onToggleInstantShare = viewModel::setInstantShareEnabled,
                                    onRetryTransfer = viewModel::retryTransfer,
                                    onDeleteTransfer = viewModel::deleteTransferRecord,
                                    onClearCompleted = viewModel::clearCompletedTransfers
                                )
                            }
                        }

                        composable<WhatsAppWebRoute> {
                            Box(modifier = Modifier.fillMaxSize())
                        }

                        composable<QrScannerRoute> {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background
                            ) {
                                QrScannerScreen(
                                    onQrPayloadDetected = viewModel::pairFromQrPayload,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showWelcome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f)
        ) {
            WelcomeScreen(
                onFinished = { showWelcome = false }
            )
        }
    }

    activeLegalTab?.let { initialTab ->
        HelpAndLegalSheet(
            initialTab = initialTab,
            isDarkTheme = isDarkTheme,
            onToggleDarkMode = { viewModel.toggleDarkMode(isDarkTheme) },
            onOpenPlayStore = {
                activeLegalTab = null
                viewModel.checkForAppUpdate(userInitiated = true)
            },
            onDismiss = { activeLegalTab = null }
        )
    }

    uiState.stagedBatch?.let { batch ->
        ShareReviewBottomSheet(
            batch = batch,
            activePin = uiState.activePin,
            isBundlingZip = uiState.isBundlingZip,
            onToggleBundleZip = viewModel::toggleBundleAsZip,
            onRemoveItem = viewModel::removeStagedItem,
            onConfirmSend = viewModel::confirmSendStagedBatch,
            onPairPinFirst = {
                viewModel.dismissStagedBatch()
                navigateTopLevel(SendToDesktopRoute)
                viewModel.showSnackbar("Enter or scan your 6-character Desktop PIN first.")
            },
            onDismiss = viewModel::dismissStagedBatch
        )
    }

    if (uiState.scannedChatItems.isNotEmpty()) {
        WhatsAppChatSelectSheet(
            items = uiState.scannedChatItems,
            activePin = uiState.activePin,
            onPairPinFirst = {
                viewModel.dismissChatSelectSheet()
                navigateTopLevel(SendToDesktopRoute)
                viewModel.showSnackbar("Enter or scan your 6-character Desktop PIN first.")
            },
            onScanOlder = {
                whatsAppSessionPool.webViews[uiState.scannedAccountSlot]?.evaluateJavascript(
                    `in`.share.yourview.webview.BlobDownloaderBridge.buildScanOlderChatMediaScript(),
                    null
                )
            },
            onConfirmSelected = { selected, bundleAsZip ->
                viewModel.prepareChatSelectionBatch(selected.size, bundleAsZip)
                whatsAppSessionPool.dispatchSelectedChatItems(uiState.scannedAccountSlot, selected)
            },
            onDismiss = viewModel::dismissChatSelectSheet
        )
    }

    if (uiState.showWhatsAppCaptureSheet && uiState.whatsAppCapturedItems.isNotEmpty()) {
        WhatsAppBlobBottomSheet(
            captures = uiState.whatsAppCapturedItems,
            activePin = uiState.activePin,
            bundleAsZip = uiState.whatsAppBundleAsZip,
            isBundlingZip = uiState.isBundlingZip,
            autoSendEnabled = uiState.autoSendWhatsAppDownloads,
            onToggleBundleZip = viewModel::toggleWhatsAppBundleZip,
            onToggleAutoSend = viewModel::setAutoSendWhatsAppDownloads,
            onRemoveItem = viewModel::removeWhatsAppCapturedItem,
            onAddMore = viewModel::minimizeWhatsAppCaptureSheet,
            onConfirmSend = viewModel::confirmSendWhatsAppBatch,
            onClearAll = viewModel::dismissWhatsAppBatch
        )
    }

    uiState.availableUpdate?.let { update ->
        UpdateAvailableDialog(
            updateInfo = update,
            onUpdateNow = { info ->
                viewModel.openAppUpdateDownload(info)
            },
            onDismiss = viewModel::dismissAppUpdateDialog
        )
    }
}
