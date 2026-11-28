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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import `in`.share.yourview.ui.QrScannerScreen
import `in`.share.yourview.ui.SendToDesktopScreen
import `in`.share.yourview.ui.ShareReviewBottomSheet
import `in`.share.yourview.ui.UpdateAvailableDialog
import `in`.share.yourview.ui.WhatsAppBlobBottomSheet
import `in`.share.yourview.ui.WhatsAppChatSelectSheet
import `in`.share.yourview.ui.WhatsAppWebWorkspaceScreen
import `in`.share.yourview.ui.theme.Share2YVTheme
import `in`.share.yourview.ui.theme.YvBorder
import `in`.share.yourview.ui.theme.YvInk
import `in`.share.yourview.ui.theme.YvMuted
import `in`.share.yourview.ui.theme.YvPrimary
import `in`.share.yourview.ui.theme.YvPrimaryDark
import `in`.share.yourview.ui.theme.YvSoftAccent
import `in`.share.yourview.ui.theme.YvSurface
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
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        shareViewModel.handleUpdateNotificationIntent(intent)

        setContent {
            val windowSize = calculateWindowSizeClass(this)
            Share2YVTheme {
                Share2YVAppShell(
                    viewModel = shareViewModel,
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
    useNavRail: Boolean
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val context = LocalContext.current
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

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
                    viewModel.checkForAppUpdate(userInitiated = false)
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

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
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

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = YvInk,
                    contentColor = YvSurface,
                    shape = RoundedCornerShape(6.dp)
                )
            }
        },
        bottomBar = {
            if (!useNavRail && !isScannerOpen && !isImeVisible && !inWhatsAppSubPage) {
                Column {
                    HorizontalDivider(color = YvBorder, thickness = 1.dp)
                    NavigationBar(
                        containerColor = YvSurface,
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
                                selectedIconColor = YvPrimaryDark,
                                selectedTextColor = YvPrimaryDark,
                                indicatorColor = YvSoftAccent,
                                unselectedIconColor = YvMuted,
                                unselectedTextColor = YvMuted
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
                                selectedIconColor = YvPrimaryDark,
                                selectedTextColor = YvPrimaryDark,
                                indicatorColor = YvSoftAccent,
                                unselectedIconColor = YvMuted,
                                unselectedTextColor = YvMuted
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
                                    selectedIconColor = YvPrimaryDark,
                                    selectedTextColor = YvPrimaryDark,
                                    indicatorColor = YvSoftAccent,
                                    unselectedIconColor = YvMuted,
                                    unselectedTextColor = YvMuted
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
            if (useNavRail && !isScannerOpen) {
                NavigationRail(
                    containerColor = YvSurface,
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
                            selectedIconColor = YvPrimaryDark,
                            selectedTextColor = YvPrimaryDark,
                            indicatorColor = YvSoftAccent,
                            unselectedIconColor = YvMuted,
                            unselectedTextColor = YvMuted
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
                            selectedIconColor = YvPrimaryDark,
                            selectedTextColor = YvPrimaryDark,
                            indicatorColor = YvSoftAccent,
                            unselectedIconColor = YvMuted,
                            unselectedTextColor = YvMuted
                        )
                    )
                }
                VerticalDivider(color = YvBorder, thickness = 1.dp)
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
                                onRecentPinClicked = viewModel::pairPin,
                                onRefreshHeartbeat = viewModel::refreshHeartbeat,
                                onCheckForUpdates = { viewModel.checkForAppUpdate(userInitiated = true) },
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
