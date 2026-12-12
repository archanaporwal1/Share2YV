package `in`.share.yourview.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerController
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import `in`.share.yourview.R
import `in`.share.yourview.data.WhatsAppSessionCacheStore
import `in`.share.yourview.ui.theme.YvTheme
import `in`.share.yourview.webview.BlobDownloaderBridge
import `in`.share.yourview.webview.ChatSelectableItem
import `in`.share.yourview.webview.WhatsAppBlobCapture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val WHATSAPP_WEB_URL = "https://web.whatsapp.com"

/**
 * Holds live isolated WebView instances across Compose tab switches so WhatsApp Web
 * encrypted message syncing, IndexedDB sessions, and open chats never reload or stall
 * when the user switches to the "Send to Desktop" tab.
 */
class WhatsAppWebSessionPool(context: Context) {
    private val appContext = context.applicationContext
    val multiProfileSupported: Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    val sessionCacheStore = WhatsAppSessionCacheStore(appContext)

    val webViews = mutableStateMapOf<Int, WebView>()
    val loadingStates = mutableStateMapOf<Int, Boolean>()
    val canGoBackStates = mutableStateMapOf<Int, Boolean>()
    val hasOpenChatStates = mutableStateMapOf<Int, Boolean>()
    val showingChatListStates = mutableStateMapOf<Int, Boolean>()
    val savedSessionStates = mutableStateMapOf(
        1 to sessionCacheStore.hasSavedSession(1),
        2 to sessionCacheStore.hasSavedSession(2),
        3 to sessionCacheStore.hasSavedSession(3)
    )

    var selectedAccount by mutableIntStateOf(sessionCacheStore.getLastSelectedAccount())
    val initializedAccounts = mutableStateMapOf(selectedAccount to true)
    var autoFitScreen by mutableStateOf(true)
    var isHeaderSkipped by mutableStateOf(false)

    private val poolScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val docStartScriptHandlers = ConcurrentHashMap<Int, ScriptHandler>()
    private val sessionClearedFlags = ConcurrentHashMap<Int, Boolean>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    var currentAutoFit: Boolean = true
    var currentOnBlobCaptured: (WhatsAppBlobCapture) -> Unit = {}
    var currentOnChatItemsScanned: (Int, List<ChatSelectableItem>, Boolean) -> Unit = { _, _, _ -> }
    var currentOnError: (String) -> Unit = {}
    var currentFileChooserLauncher: ((ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Unit)? = null
    var currentCameraPermissionRequester: ((PermissionRequest) -> Unit)? = null
    var currentWebPermissionCanceler: ((PermissionRequest) -> Unit)? = null
    var pendingFilePathCallback: ValueCallback<Array<Uri>>? = null
    var pendingWebPermissionRequest: PermissionRequest? = null

    private var webViewCachePrepared = false

    private fun ensureWebViewCacheReady() {
        if (webViewCachePrepared) return
        webViewCachePrepared = true
        runCatching {
            val baseCache = appContext.cacheDir
            val requiredDirs = listOf(
                File(baseCache, "WebView/Default/HTTP Cache/Code Cache/js"),
                File(baseCache, "WebView/Default/HTTP Cache/Code Cache/wasm"),
                File(baseCache, "WebView/Default/HTTP Cache/Cache_Data")
            )
            requiredDirs.forEach { target ->
                var curr: File? = target
                val chain = mutableListOf<File>()
                while (curr != null && curr != baseCache) {
                    chain.add(curr)
                    curr = curr.parentFile
                }
                for (dir in chain.asReversed()) {
                    if (dir.exists() && !dir.isDirectory) {
                        dir.delete()
                    }
                    if (!dir.exists()) {
                        dir.mkdir()
                    }
                }
            }
        }
        runCatching {
            val webViewDataDir = File(appContext.dataDir, "app_webview")
            if (webViewDataDir.isDirectory) {
                listOf("variations_seed", "variations_seed_new").forEach { seedName ->
                    val seedFile = File(webViewDataDir, seedName)
                    if (seedFile.isFile && seedFile.length() == 0L) {
                        seedFile.delete()
                    }
                }
            }
        }
        if (!multiProfileSupported) {
            runCatching {
                val swSettings = ServiceWorkerController.getInstance().serviceWorkerWebSettings
                swSettings.allowContentAccess = true
                swSettings.allowFileAccess = true
                swSettings.blockNetworkLoads = false
                swSettings.cacheMode = WebSettings.LOAD_DEFAULT
            }
        }
    }

    fun selectAccount(slot: Int) {
        if (slot !in 1..3) return
        initializedAccounts[slot] = true
        selectedAccount = slot
        persistenceScope.launch {
            sessionCacheStore.setLastSelectedAccount(slot)
        }
    }

    private fun cookieManagerForSlot(slot: Int): CookieManager {
        return if (multiProfileSupported && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching { ProfileStore.getInstance().getProfile("wa_account_$slot")?.cookieManager }.getOrNull()
                ?: CookieManager.getInstance()
        } else {
            CookieManager.getInstance()
        }
    }

    fun resumeActive() {
        webViews[selectedAccount]?.let { wv ->
            wv.onResume()
            wv.resumeTimers()
        }
    }

    fun flushAllCookies() {
        if (webViews.isEmpty()) return
        if (multiProfileSupported) {
            webViews.keys.forEach { slot ->
                runCatching {
                    ProfileStore.getInstance().getProfile("wa_account_$slot")?.cookieManager?.flush()
                }
            }
        } else {
            runCatching { CookieManager.getInstance().flush() }
        }
    }

    fun persistAllSessions() {
        flushAllCookies()
        val activeSlots = webViews.keys.toList()
        activeSlots.forEach { slot ->
            webViews[slot]?.evaluateJavascript(
                BlobDownloaderBridge.buildCaptureSessionSnapshotScript(),
                null
            )
            if (sessionClearedFlags[slot] != true) {
                val cookieMgr = cookieManagerForSlot(slot)
                val cookies = sessionCacheStore.captureCookiesFromManager(cookieMgr)
                if (cookies.isNotEmpty()) {
                    persistenceScope.launch {
                        sessionCacheStore.saveFromCapture(
                            slot = slot,
                            cookiesByUrl = cookies,
                            localStorageJson = null,
                            isLoggedIn = false
                        )
                    }
                }
            }
        }
    }

    fun dispatchSelectedChatItems(accountSlot: Int, items: List<ChatSelectableItem>) {
        val wv = webViews[accountSlot] ?: return
        wv.evaluateJavascript(BlobDownloaderBridge.BRIDGE_JS_SCRIPT, null)
        items.forEachIndexed { idx, item ->
            val blobUrl = item.blobUrl
            val docIndex = item.docIndex
            val msgDataId = item.msgDataId
            val textContent = item.textContent
            when {
                !textContent.isNullOrBlank() -> {
                    poolScope.launch {
                        val stagedNote = `in`.share.yourview.data.ShareStagingHelper.stageTextNote(appContext, textContent)
                        currentOnBlobCaptured(
                            WhatsAppBlobCapture(
                                id = stagedNote.id,
                                accountIndex = accountSlot,
                                fileName = stagedNote.displayName,
                                mimeType = stagedNote.mimeType,
                                sizeBytes = stagedNote.sizeBytes,
                                localFilePath = stagedNote.localFilePath
                            )
                        )
                    }
                }
                !blobUrl.isNullOrBlank() -> {
                    wv.evaluateJavascript(
                        BlobDownloaderBridge.buildBridgeCallForUrl(blobUrl, item.title, null),
                        null
                    )
                }
                docIndex != null || !msgDataId.isNullOrBlank() || item.kind == "document" -> {
                    wv.evaluateJavascript(
                        BlobDownloaderBridge.buildTriggerDocDownloadScript(
                            docIndex = docIndex,
                            msgDataId = msgDataId,
                            scrollY = item.scrollY,
                            docTitle = item.title
                        ),
                        null
                    )
                }
            }
        }
    }

    fun getOrCreateWebView(
        slot: Int,
        autoFitScreen: Boolean,
        coroutineScope: CoroutineScope
    ): WebView {
        webViews[slot]?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            existing.onResume()
            existing.resumeTimers()
            return existing
        }
        ensureWebViewCacheReady()
        return createIsolatedWhatsAppWebView(
            context = appContext,
            accountSlot = slot,
            multiProfileSupported = multiProfileSupported,
            autoFitScreen = autoFitScreen,
            onLoadingChanged = { loadingStates[slot] = it },
            onCanGoBackChanged = { canGoBackStates[slot] = it },
            onChatPaneStateChanged = { hasOpenChat, showingChatList ->
                hasOpenChatStates[slot] = hasOpenChat
                showingChatListStates[slot] = showingChatList
            },
            onChatItemsScanned = { items, append -> currentOnChatItemsScanned(slot, items, append) },
            onBlobCaptured = { capture -> currentOnBlobCaptured(capture) },
            onHttpDownload = { url, userAgent, contentDisposition, mimeType ->
                coroutineScope.launch {
                    downloadDirectUrlToBridge(
                        context = appContext,
                        httpClient = httpClient,
                        accountSlot = slot,
                        multiProfileSupported = multiProfileSupported,
                        url = url,
                        userAgent = userAgent,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        onCaptured = { capture -> currentOnBlobCaptured(capture) },
                        onError = { err -> currentOnError(err) }
                    )
                }
            },
            onFileChooser = { callback, params ->
                val launcher = currentFileChooserLauncher
                if (launcher != null) {
                    launcher(callback, params)
                } else {
                    callback.onReceiveValue(null)
                }
            },
            onWebPermissionRequest = { request ->
                val requester = currentCameraPermissionRequester
                if (requester != null) {
                    requester(request)
                } else {
                    runCatching { request.deny() }
                }
            },
            onWebPermissionCanceled = { request ->
                currentWebPermissionCanceler?.invoke(request)
            },
            onRendererGone = { deadView ->
                if (webViews[slot] === deadView) {
                    docStartScriptHandlers.remove(slot)
                    (deadView.parent as? ViewGroup)?.removeView(deadView)
                    runCatching { deadView.destroy() }
                    webViews.remove(slot)
                }
                currentOnError("WhatsApp Web restarted after low memory. Tap Refresh if needed.")
            },
            sessionCacheStore = sessionCacheStore,
            isSessionCleared = { sessionClearedFlags[slot] == true },
            onRegisterDocumentStartScript = { handler ->
                docStartScriptHandlers[slot] = handler
            },
            onSessionStorageSnapshot = { jsonPayload, isLoggedIn ->
                sessionClearedFlags[slot] = false
                val cookieMgr = cookieManagerForSlot(slot)
                runCatching { cookieMgr.flush() }
                val cookies = sessionCacheStore.captureCookiesFromManager(cookieMgr)
                persistenceScope.launch {
                    val saved = sessionCacheStore.saveFromCapture(
                        slot = slot,
                        cookiesByUrl = cookies,
                        localStorageJson = jsonPayload,
                        isLoggedIn = isLoggedIn
                    )
                    val hasSaved = WhatsAppSessionCacheStore.hasAuthenticatedSessionKeys(saved.localStorage) ||
                        saved.cookiesByUrl.isNotEmpty()
                    withContext(Dispatchers.Main) {
                        savedSessionStates[slot] = hasSaved
                    }
                }
            },
            onSessionStorageCleared = {
                sessionClearedFlags[slot] = true
                docStartScriptHandlers.remove(slot)?.remove()
                runCatching { cookieManagerForSlot(slot).flush() }
                savedSessionStates[slot] = false
                persistenceScope.launch {
                    sessionCacheStore.clearSession(slot)
                }
            },
            onError = { err -> currentOnError(err) }
        ).also { created ->
            webViews[slot] = created
        }
    }

    fun destroyAll() {
        pendingFilePathCallback?.onReceiveValue(null)
        pendingFilePathCallback = null
        runCatching { pendingWebPermissionRequest?.deny() }
        pendingWebPermissionRequest = null
        persistAllSessions()
        poolScope.cancel()
        docStartScriptHandlers.clear()
        webViews.values.forEach { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
        webViews.clear()
    }
}

@Composable
fun WhatsAppWebWorkspaceScreen(
    sessionPool: WhatsAppWebSessionPool,
    activePin: String,
    stagedCaptureCount: Int,
    isVisibleTab: Boolean = true,
    isDarkTheme: Boolean = false,
    onOpenCaptureBatchSheet: () -> Unit,
    onChatItemsScanned: (Int, List<ChatSelectableItem>, Boolean) -> Unit,
    onBlobCaptured: (WhatsAppBlobCapture) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = YvTheme.colors
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    val selectedAccount = sessionPool.selectedAccount
    val autoFitScreen = sessionPool.autoFitScreen

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = sessionPool.pendingFilePathCallback
        sessionPool.pendingFilePathCallback = null
        if (callback == null) return@rememberLauncherForActivityResult

        val uris = if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val list = mutableListOf<Uri>()
            val clipData = data?.clipData
            if (clipData != null) {
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i)?.uri?.let(list::add)
                }
            }
            data?.data?.let { single ->
                if (single !in list) list.add(single)
            }
            if (list.isNotEmpty()) {
                list.toTypedArray()
            } else {
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
            }
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val req = sessionPool.pendingWebPermissionRequest
        sessionPool.pendingWebPermissionRequest = null
        if (req == null) return@rememberLauncherForActivityResult
        val grantedResources = buildGrantedWebResources(context, req)
        if (grantedResources.isNotEmpty()) {
            runCatching { req.grant(grantedResources) }.onFailure { runCatching { req.deny() } }
        } else {
            runCatching { req.deny() }
            onError("Allow Camera or Microphone permission in Settings to use this WhatsApp feature.")
        }
    }

    sessionPool.currentAutoFit = autoFitScreen
    sessionPool.currentOnChatItemsScanned = onChatItemsScanned
    sessionPool.currentOnBlobCaptured = onBlobCaptured
    sessionPool.currentOnError = onError
    sessionPool.currentFileChooserLauncher = { callback, params ->
        sessionPool.pendingFilePathCallback?.onReceiveValue(null)
        sessionPool.pendingFilePathCallback = callback
        val chooserIntent = buildFileChooserChooserIntent(params)
        runCatching {
            fileChooserLauncher.launch(chooserIntent)
        }.onFailure {
            val docFallback = buildFileChooserIntent(params, Intent.ACTION_OPEN_DOCUMENT)
            runCatching {
                fileChooserLauncher.launch(docFallback)
            }.onFailure {
                sessionPool.pendingFilePathCallback?.onReceiveValue(null)
                sessionPool.pendingFilePathCallback = null
                onError("Unable to open file picker on this device.")
            }
        }
    }
    sessionPool.currentCameraPermissionRequester = { request ->
        val missingPermissions = mutableListOf<String>()
        if (request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.CAMERA)
        }
        if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.RECORD_AUDIO)
        }
        if (missingPermissions.isEmpty()) {
            val granted = buildGrantedWebResources(context, request)
            if (granted.isNotEmpty()) {
                runCatching { request.grant(granted) }.onFailure { runCatching { request.deny() } }
            } else {
                runCatching { request.deny() }
            }
        } else {
            sessionPool.pendingWebPermissionRequest?.let { old -> runCatching { old.deny() } }
            sessionPool.pendingWebPermissionRequest = request
            mediaPermissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }
    sessionPool.currentWebPermissionCanceler = { request ->
        if (sessionPool.pendingWebPermissionRequest === request) {
            sessionPool.pendingWebPermissionRequest = null
        }
    }

    val activeHasOpenChat = sessionPool.hasOpenChatStates[selectedAccount] == true
    val activeShowingList = sessionPool.showingChatListStates[selectedAccount] == true
    val activeCanGoBack = sessionPool.canGoBackStates[selectedAccount] == true

    val inSubPage = autoFitScreen && activeHasOpenChat && !activeShowingList
    val showWorkspaceHeader = isVisibleTab && !inSubPage && !sessionPool.isHeaderSkipped

    BackHandler(enabled = isVisibleTab && (inSubPage || activeCanGoBack)) {
        if (inSubPage) {
            sessionPool.webViews[selectedAccount]?.evaluateJavascript(
                BlobDownloaderBridge.buildShowChatListScript(),
                null
            )
        } else {
            sessionPool.webViews[selectedAccount]?.goBack()
        }
    }

    LaunchedEffect(autoFitScreen, selectedAccount) {
        sessionPool.webViews[selectedAccount]?.let { wv ->
            wv.onResume()
            wv.resumeTimers()
            if (wv.settings.useWideViewPort != !autoFitScreen) {
                wv.settings.useWideViewPort = !autoFitScreen
            }
            if (wv.settings.loadWithOverviewMode != !autoFitScreen) {
                wv.settings.loadWithOverviewMode = !autoFitScreen
            }
            wv.settings.textZoom = 100
            wv.settings.layoutAlgorithm = if (autoFitScreen) {
                WebSettings.LayoutAlgorithm.NORMAL
            } else {
                WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            }
            wv.evaluateJavascript(BlobDownloaderBridge.buildResponsiveModeScript(autoFitScreen), null)
        }
    }

    LaunchedEffect(isDarkTheme, selectedAccount) {
        sessionPool.webViews[selectedAccount]?.let { wv ->
            wv.setBackgroundColor(
                if (isDarkTheme) android.graphics.Color.parseColor("#0C1210")
                else android.graphics.Color.parseColor("#F1F0EA")
            )
            wv.evaluateJavascript(
                "(function(){try{if(document.body){document.body.classList.toggle('dark',$isDarkTheme);}}catch(_){}})();",
                null
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        if (showWorkspaceHeader) {
            // Skippable Editorial Workspace Header (only shown on list view when not skipped)
            Surface(
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (autoFitScreen && activeHasOpenChat && !activeShowingList) {
                            Surface(
                                modifier = Modifier
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        sessionPool.webViews[selectedAccount]?.evaluateJavascript(
                                            BlobDownloaderBridge.buildShowChatListScript(),
                                            null
                                        )
                                    }
                                    .testTag("wa_chats_back_chip"),
                                shape = RoundedCornerShape(8.dp),
                                color = colors.softAccent,
                                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.wa_chats_back),
                                        tint = colors.primaryDark,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.wa_chats_back),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.primaryDark,
                                        maxLines = 1
                                    )
                                }
                            }

                            Text(
                                text = if (activePin.isNotBlank()) "PIN $activePin · A$selectedAccount" else "Account $selectedAccount",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = if (activePin.isNotBlank()) colors.primary else colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Image(
                                painter = painterResource(id = R.drawable.ic_yv_logo),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            )

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.wa_workspace_short_title),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        if (activePin.isNotBlank()) {
                                            append("PIN $activePin")
                                        } else {
                                            append("Pair PIN")
                                        }
                                        append(" · ")
                                        append(if (autoFitScreen) "Fit" else "Wide")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (activePin.isNotBlank()) colors.primary else colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    sessionPool.webViews[selectedAccount]?.evaluateJavascript(
                                        BlobDownloaderBridge.buildScanChatMediaScript(),
                                        null
                                    )
                                }
                                .testTag("wa_grab_chat_files_button"),
                            shape = RoundedCornerShape(8.dp),
                            color = colors.softAccent,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CollectionsBookmark,
                                    contentDescription = null,
                                    tint = colors.primaryDark,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.wa_grab_chat_media_short),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.primaryDark,
                                    maxLines = 1
                                )
                            }
                        }

                        IconButton(
                            onClick = { sessionPool.autoFitScreen = !autoFitScreen },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("wa_screen_fit_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FitScreen,
                                contentDescription = if (autoFitScreen) {
                                    stringResource(R.string.wa_fit_auto)
                                } else {
                                    stringResource(R.string.wa_fit_wide)
                                },
                                tint = if (autoFitScreen) colors.primary else colors.muted
                            )
                        }

                        IconButton(
                            onClick = { sessionPool.webViews[selectedAccount]?.reload() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("wa_reload_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.wa_reload_desc)
                            )
                        }

                        IconButton(
                            onClick = { sessionPool.isHeaderSkipped = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("wa_skip_header_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.wa_skip_header),
                                tint = colors.muted
                            )
                        }
                    }
                }

                // Segmented Account Chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        1 to stringResource(R.string.wa_account_1),
                        2 to stringResource(R.string.wa_account_2),
                        3 to stringResource(R.string.wa_account_3)
                    ).forEach { (slot, label) ->
                        val isSelected = selectedAccount == slot
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    sessionPool.selectAccount(slot)
                                }
                                .testTag("wa_account_chip_$slot"),
                            shape = RoundedCornerShape(6.dp),
                            color = if (isSelected) colors.primary else colors.background,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) colors.primaryDark else colors.border
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isSelected -> Color.White
                                                sessionPool.initializedAccounts[slot] == true ||
                                                    sessionPool.savedSessionStates[slot] == true -> colors.primary
                                                else -> colors.muted.copy(alpha = 0.4f)
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) Color.White else colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (!sessionPool.multiProfileSupported) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = colors.warningBg,
                        border = BorderStroke(1.dp, colors.warningInk.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = colors.warningInk,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = stringResource(R.string.wa_legacy_profile_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.warningInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            }

            if (sessionPool.loadingStates[selectedAccount] == true) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.primary,
                    trackColor = colors.softAccent
                )
            }
        }

        // Container keeping initialized isolated WebViews mounted and syncing
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            listOf(1, 2, 3).forEach { slot ->
                if (sessionPool.initializedAccounts[slot] == true) {
                    key(slot) {
                        val isSelectedSlot = selectedAccount == slot
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = {
                                sessionPool.getOrCreateWebView(
                                    slot = slot,
                                    autoFitScreen = autoFitScreen,
                                    coroutineScope = coroutineScope
                                )
                            },
                            update = { wv ->
                                val showThisView = isVisibleTab && isSelectedSlot
                                wv.keepScreenOn = showThisView
                                val targetVisibility = if (showThisView) View.VISIBLE else View.INVISIBLE
                                val becameVisible = wv.visibility != targetVisibility && showThisView
                                if (wv.visibility != targetVisibility) {
                                    wv.visibility = targetVisibility
                                }
                                wv.importantForAccessibility = if (showThisView) {
                                    View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                } else {
                                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                }
                                if (becameVisible) {
                                    wv.onResume()
                                    wv.resumeTimers()
                                    wv.evaluateJavascript(BlobDownloaderBridge.BRIDGE_JS_SCRIPT, null)
                                    wv.evaluateJavascript(BlobDownloaderBridge.buildResponsiveModeScript(autoFitScreen), null)
                                }
                            }
                        )
                    }
                }
            }

            if (isVisibleTab && stagedCaptureCount > 0) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(14.dp)
                        .fillMaxWidth()
                        .testTag("wa_staged_batch_tray"),
                    shape = RoundedCornerShape(8.dp),
                    color = colors.floatingTrayBg,
                    border = BorderStroke(1.dp, colors.primary),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.UploadFile,
                                contentDescription = null,
                                tint = colors.goldAccent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "$stagedCaptureCount file(s) staged for ${activePin.ifBlank { "Laptop" }}",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.floatingTrayInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = onOpenCaptureBatchSheet,
                            modifier = Modifier.height(48.dp),
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary
                            )
                        ) {
                            Text("Review & Send")
                        }
                    }
                }
            }
        }
    }
}

internal fun resolveAcceptedMimeTypes(acceptTypes: Array<String>?): List<String> {
    val rawTokens = acceptTypes
        .orEmpty()
        .flatMap { it.split(',') }
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }

    val mimeMap = runCatching { MimeTypeMap.getSingleton() }.getOrNull()
    return rawTokens.mapNotNull { token ->
        when {
            token == "*/*" -> "*/*"
            token.contains('/') -> token
            else -> {
                val ext = token.removePrefix(".")
                runCatching { mimeMap?.getMimeTypeFromExtension(ext) }.getOrNull()
                    ?: fallbackMimeForExtension(ext)
            }
        }
    }.distinct()
}

private fun fallbackMimeForExtension(ext: String): String? = when (ext) {
    "pdf" -> "application/pdf"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xls" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "ppt" -> "application/vnd.ms-powerpoint"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "txt" -> "text/plain"
    "csv" -> "text/csv"
    "zip" -> "application/zip"
    "rar" -> "application/vnd.rar"
    "7z" -> "application/x-7z-compressed"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "svg" -> "image/svg+xml"
    "webp" -> "image/webp"
    "heic" -> "image/heic"
    "heif" -> "image/heif"
    "mp4" -> "video/mp4"
    "mov" -> "video/quicktime"
    "mkv" -> "video/x-matroska"
    "3gp", "3gpp" -> "video/3gpp"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "ogg", "opus" -> "audio/ogg"
    "aac" -> "audio/aac"
    "wav" -> "audio/wav"
    "vcf" -> "text/vcard"
    "ics" -> "text/calendar"
    "apk" -> "application/vnd.android.package-archive"
    else -> null
}

private fun buildFileChooserChooserIntent(
    params: WebChromeClient.FileChooserParams?
): Intent {
    val resolvedMimes = resolveAcceptedMimeTypes(params?.acceptTypes)
    val isMediaOnly = resolvedMimes.isNotEmpty() &&
        !resolvedMimes.contains("*/*") &&
        resolvedMimes.all { it.startsWith("image/") || it.startsWith("video/") }

    val primary = if (isMediaOnly) {
        buildFileChooserIntent(params, Intent.ACTION_GET_CONTENT)
    } else {
        buildFileChooserIntent(params, Intent.ACTION_OPEN_DOCUMENT)
    }
    val secondary = if (isMediaOnly) {
        buildFileChooserIntent(params, Intent.ACTION_OPEN_DOCUMENT)
    } else {
        buildFileChooserIntent(params, Intent.ACTION_GET_CONTENT)
    }
    return Intent.createChooser(primary, "Attach via WhatsApp").apply {
        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(secondary))
    }
}

internal fun buildFileChooserIntent(
    params: WebChromeClient.FileChooserParams?,
    action: String
): Intent {
    val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
    val rawTokens = params?.acceptTypes
        .orEmpty()
        .flatMap { it.split(',') }
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
    val resolvedMimes = resolveAcceptedMimeTypes(params?.acceptTypes)

    val useWildcard = resolvedMimes.isEmpty() ||
        resolvedMimes.contains("*/*") ||
        (rawTokens.isNotEmpty() && resolvedMimes.size < rawTokens.size)

    return Intent(action).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (useWildcard) {
            type = "*/*"
        } else if (resolvedMimes.size == 1) {
            type = resolvedMimes.first()
        } else {
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, resolvedMimes.toTypedArray())
        }
        if (allowMultiple) {
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
    }
}

private fun buildGrantedWebResources(
    context: Context,
    request: PermissionRequest
): Array<String> {
    val allowed = mutableListOf<String>()
    if (request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    ) {
        allowed.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
    }
    if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    ) {
        allowed.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
    }
    return allowed.toTypedArray()
}

private fun buildMatchedDesktopChromeUserAgent(context: Context): String {
    val pkg = WebViewCompat.getCurrentWebViewPackage(context)
    val major = pkg?.versionName?.substringBefore('.')?.toIntOrNull() ?: 133
    return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
}

private fun isAllowedWhatsAppHost(host: String): Boolean {
    val clean = host.lowercase()
    return clean == "whatsapp.com" || clean.endsWith(".whatsapp.com") ||
        clean == "whatsapp.net" || clean.endsWith(".whatsapp.net") ||
        clean == "fbcdn.net" || clean.endsWith(".fbcdn.net")
}

@SuppressLint("SetJavaScriptEnabled")
private fun createIsolatedWhatsAppWebView(
    context: Context,
    accountSlot: Int,
    multiProfileSupported: Boolean,
    autoFitScreen: Boolean,
    onLoadingChanged: (Boolean) -> Unit,
    onCanGoBackChanged: (Boolean) -> Unit,
    onChatPaneStateChanged: (hasOpenChat: Boolean, showingChatList: Boolean) -> Unit,
    onChatItemsScanned: (List<ChatSelectableItem>, Boolean) -> Unit,
    onBlobCaptured: (WhatsAppBlobCapture) -> Unit,
    onHttpDownload: (String, String, String, String) -> Unit,
    onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Unit,
    onWebPermissionRequest: (PermissionRequest) -> Unit,
    onWebPermissionCanceled: (PermissionRequest) -> Unit,
    onRendererGone: (WebView) -> Unit,
    sessionCacheStore: WhatsAppSessionCacheStore,
    isSessionCleared: () -> Boolean,
    onRegisterDocumentStartScript: (ScriptHandler) -> Unit,
    onSessionStorageSnapshot: (String, Boolean) -> Unit,
    onSessionStorageCleared: () -> Unit,
    onError: (String) -> Unit
): WebView {
    val webView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        isFocusable = true
        isFocusableInTouchMode = true
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }

    if (multiProfileSupported) {
        val profileName = "wa_account_$accountSlot"
        ProfileStore.getInstance().getOrCreateProfile(profileName)
        WebViewCompat.setProfile(webView, profileName)
    }

    val cookieManager = if (multiProfileSupported && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        ProfileStore.getInstance().getProfile("wa_account_$accountSlot")?.cookieManager
            ?: CookieManager.getInstance()
    } else {
        CookieManager.getInstance()
    }
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)

    // Restore cached session cookies before the initial WhatsApp Web request is sent
    sessionCacheStore.restoreCookiesIntoManager(accountSlot, cookieManager)

    // Register synchronous document-start localStorage restoration before WhatsApp JS boots
    val cachedLocalStorage = sessionCacheStore.loadSnapshot(accountSlot)?.localStorage.orEmpty()
    val hasDocStartSupport = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    if (cachedLocalStorage.isNotEmpty() && hasDocStartSupport) {
        val restoreScript = BlobDownloaderBridge.buildDocumentStartLocalStorageScript(cachedLocalStorage)
        if (restoreScript.isNotEmpty()) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    restoreScript,
                    setOf(WHATSAPP_WEB_URL)
                )
            }.onSuccess(onRegisterDocumentStartScript)
        }
    }

    val desktopUa = buildMatchedDesktopChromeUserAgent(context)

    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        allowFileAccess = true
        allowContentAccess = true
        javaScriptCanOpenWindowsAutomatically = true
        mediaPlaybackRequiresUserGesture = false
        cacheMode = WebSettings.LOAD_DEFAULT
        userAgentString = desktopUa
        useWideViewPort = !autoFitScreen
        loadWithOverviewMode = !autoFitScreen
        textZoom = 100
        layoutAlgorithm = if (autoFitScreen) {
            WebSettings.LayoutAlgorithm.NORMAL
        } else {
            WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
        }
        builtInZoomControls = !autoFitScreen
        displayZoomControls = false
        setSupportMultipleWindows(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }

    val bridge = BlobDownloaderBridge(
        context = context.applicationContext,
        accountIndex = accountSlot,
        onCaptured = onBlobCaptured,
        onChatItemsScanned = onChatItemsScanned,
        onChatPaneStateChanged = onChatPaneStateChanged,
        onExternalUrl = { url ->
            runCatching {
                val external = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(external)
            }.onFailure {
                onError("Unable to open link.")
            }
        },
        onSessionStorageSnapshot = onSessionStorageSnapshot,
        onSessionStorageCleared = onSessionStorageCleared,
        onError = onError
    )
    webView.addJavascriptInterface(bridge, BlobDownloaderBridge.JS_INTERFACE_NAME)

    webView.webChromeClient = object : WebChromeClient() {
        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?
        ): Boolean {
            if (filePathCallback == null) return false
            onFileChooser(filePathCallback, fileChooserParams)
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest?) {
            if (request != null) {
                onWebPermissionRequest(request)
            }
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest?) {
            if (request != null) {
                onWebPermissionCanceled(request)
            }
        }
    }
    webView.webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            onLoadingChanged(true)
            onCanGoBackChanged(view?.canGoBack() == true)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            if (!hasDocStartSupport && !isSessionCleared()) {
                val fallbackStorage = sessionCacheStore.loadSnapshot(accountSlot)?.localStorage.orEmpty()
                if (fallbackStorage.isNotEmpty()) {
                    view?.evaluateJavascript(
                        BlobDownloaderBridge.buildFallbackRestoreLocalStorageScript(fallbackStorage),
                        null
                    )
                }
            }
            val isAutoFit = view?.settings?.useWideViewPort == false
            view?.evaluateJavascript(BlobDownloaderBridge.BRIDGE_JS_SCRIPT, null)
            view?.evaluateJavascript(BlobDownloaderBridge.buildResponsiveModeScript(isAutoFit), null)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            onLoadingChanged(false)
            onCanGoBackChanged(view?.canGoBack() == true)
            runCatching { cookieManager.flush() }
            if (!hasDocStartSupport && !isSessionCleared()) {
                val fallbackStorage = sessionCacheStore.loadSnapshot(accountSlot)?.localStorage.orEmpty()
                if (fallbackStorage.isNotEmpty()) {
                    view?.evaluateJavascript(
                        BlobDownloaderBridge.buildFallbackRestoreLocalStorageScript(fallbackStorage),
                        null
                    )
                }
            }
            val isAutoFit = view?.settings?.useWideViewPort == false
            view?.evaluateJavascript(BlobDownloaderBridge.BRIDGE_JS_SCRIPT, null)
            view?.evaluateJavascript(BlobDownloaderBridge.buildResponsiveModeScript(isAutoFit), null)
            view?.evaluateJavascript(BlobDownloaderBridge.buildCaptureSessionSnapshotScript(), null)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            if (request?.isForMainFrame == true) {
                onLoadingChanged(false)
                val desc = error?.description?.toString().orEmpty()
                if (desc.isNotBlank() && !desc.contains("ERR_ABORTED", ignoreCase = true)) {
                    onError("Unable to reach WhatsApp Web ($desc). Check internet and tap Refresh.")
                }
            }
        }

        override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?
        ): Boolean {
            if (view != null) {
                onRendererGone(view)
            }
            return true
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            val url = uri.toString()
            if (url.startsWith("blob:", ignoreCase = true) || url.startsWith("data:", ignoreCase = true)) {
                view?.evaluateJavascript(BlobDownloaderBridge.BRIDGE_JS_SCRIPT, null)
                view?.evaluateJavascript(BlobDownloaderBridge.buildBridgeCallForUrl(url, null, null), null)
                return true
            }
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host.orEmpty()
            if ((scheme == "https" || scheme == "http") && isAllowedWhatsAppHost(host)) {
                return false
            }
            if (scheme == "about" || scheme == "javascript") {
                return false
            }
            // Open external chat/help links in the system browser without leaving WhatsApp Web
            runCatching {
                val external = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(external)
            }
            return true
        }
    }

    webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
        val guessedName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        if (url.startsWith("blob:", ignoreCase = true) || url.startsWith("data:", ignoreCase = true)) {
            webView.evaluateJavascript(BlobDownloaderBridge.BRIDGE_JS_SCRIPT, null)
            webView.evaluateJavascript(
                BlobDownloaderBridge.buildBridgeCallForUrl(url, guessedName, mimeType),
                null
            )
        } else if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
            onHttpDownload(url, userAgent.ifBlank { desktopUa }, contentDisposition, mimeType)
        } else {
            onError("Unsupported download URL scheme.")
        }
    }

    webView.loadUrl(WHATSAPP_WEB_URL)
    return webView
}

private suspend fun downloadDirectUrlToBridge(
    context: Context,
    httpClient: OkHttpClient,
    accountSlot: Int,
    multiProfileSupported: Boolean,
    url: String,
    userAgent: String,
    contentDisposition: String,
    mimeType: String,
    onCaptured: (WhatsAppBlobCapture) -> Unit,
    onError: (String) -> Unit
) = withContext(Dispatchers.IO) {
    val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
    val dir = File(context.cacheDir, "wa_blobs").apply { mkdirs() }
    val destFile = File(dir, "${UUID.randomUUID()}_$fileName")
    val cookieMgr = if (multiProfileSupported && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        runCatching { ProfileStore.getInstance().getProfile("wa_account_$accountSlot")?.cookieManager }.getOrNull()
            ?: CookieManager.getInstance()
    } else {
        CookieManager.getInstance()
    }
    val cookies = cookieMgr.getCookie(url).orEmpty()

    val request = Request.Builder()
        .url(url)
        .header("User-Agent", userAgent)
        .apply {
            if (cookies.isNotBlank()) header("Cookie", cookies)
        }
        .build()

    runCatching {
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("Empty download response")
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
        }
        val capture = WhatsAppBlobCapture(
            accountIndex = accountSlot,
            fileName = fileName,
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            sizeBytes = destFile.length(),
            localFilePath = destFile.absolutePath
        )
        withContext(Dispatchers.Main) {
            onCaptured(capture)
        }
    }.onFailure { err ->
        destFile.delete()
        withContext(Dispatchers.Main) {
            onError("WhatsApp download capture failed: ${err.localizedMessage}")
        }
    }
}
