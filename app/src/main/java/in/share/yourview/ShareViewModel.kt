package `in`.share.yourview

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.share.yourview.data.AppDatabase
import `in`.share.yourview.data.PairingPreferences
import `in`.share.yourview.data.PendingShareQueue
import `in`.share.yourview.data.PinParser
import `in`.share.yourview.data.PinPreferencesStore
import `in`.share.yourview.data.ShareStagingHelper
import `in`.share.yourview.data.StagedFileItem
import `in`.share.yourview.data.TransferRecordEntity
import `in`.share.yourview.data.TransferStatus
import `in`.share.yourview.network.AppUpdateInfo
import `in`.share.yourview.network.DesktopHeartbeatResult
import `in`.share.yourview.network.UpdateCheckResult
import `in`.share.yourview.network.UpdateChecker
import `in`.share.yourview.network.UpdateDownloadResult
import `in`.share.yourview.network.UpdateInstaller
import `in`.share.yourview.network.UpdateNotifier
import `in`.share.yourview.network.UploadRepository
import `in`.share.yourview.ui.WhatsAppWebSessionPool
import `in`.share.yourview.webview.ChatSelectableItem
import `in`.share.yourview.webview.WhatsAppBlobCapture
import `in`.share.yourview.worker.UpdateCheckWorker
import `in`.share.yourview.worker.UploadWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class ConnectionState {
    DISCONNECTED,
    CHECKING,
    CONNECTED,
    UNREACHABLE
}

data class StagedShareBatch(
    val items: List<StagedFileItem>,
    val bundleAsZip: Boolean = false
)

data class ShareUiState(
    val activePin: String = "",
    val pinInput: String = "",
    val recentPins: List<String> = emptyList(),
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val connectionMessage: String? = null,
    val instantShareEnabled: Boolean = true,
    val autoSendWhatsAppDownloads: Boolean = true,
    val transferHistory: List<TransferRecordEntity> = emptyList(),
    val stagedBatch: StagedShareBatch? = null,
    val scannedChatItems: List<ChatSelectableItem> = emptyList(),
    val scannedAccountSlot: Int = 1,
    val whatsAppCapturedItems: List<WhatsAppBlobCapture> = emptyList(),
    val whatsAppBundleAsZip: Boolean = false,
    val showWhatsAppCaptureSheet: Boolean = false,
    val isStagingFiles: Boolean = false,
    val isBundlingZip: Boolean = false,
    val isCheckingUpdate: Boolean = false,
    val isDownloadingUpdate: Boolean = false,
    val updateDownloadProgress: Float? = null,
    val availableUpdate: AppUpdateInfo? = null,
    val snackbarMessage: String? = null
)

private data class LocalTransientState(
    val pinInput: String = "",
    val pinInputInitialized: Boolean = false,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val connectionMessage: String? = null,
    val stagedBatch: StagedShareBatch? = null,
    val scannedChatItems: List<ChatSelectableItem> = emptyList(),
    val scannedAccountSlot: Int = 1,
    val whatsAppCapturedItems: List<WhatsAppBlobCapture> = emptyList(),
    val whatsAppBundleAsZip: Boolean = false,
    val showWhatsAppCaptureSheet: Boolean = false,
    val isStagingFiles: Boolean = false,
    val isBundlingZip: Boolean = false,
    val isCheckingUpdate: Boolean = false,
    val isDownloadingUpdate: Boolean = false,
    val updateDownloadProgress: Float? = null,
    val pendingApkInstallPath: String? = null,
    val availableUpdate: AppUpdateInfo? = null,
    val snackbarMessage: String? = null
)

class ShareViewModel(application: Application) : AndroidViewModel(application) {

    private val pinStore = PinPreferencesStore(application)
    private val transferDao = AppDatabase.getInstance(application).transferDao()
    private val uploadRepository = UploadRepository(application)
    private val updateChecker = UpdateChecker()
    val whatsAppSessionPool = WhatsAppWebSessionPool(application)

    private val transientState = MutableStateFlow(LocalTransientState())
    private var lastAutoUpdateCheckMs: Long = 0L
    private var pendingZipExpectedCount: Int = 0
    private val pendingZipCaptures = mutableListOf<WhatsAppBlobCapture>()
    private var pendingZipFlushJob: Job? = null

    val uiState: StateFlow<ShareUiState> = combine(
        pinStore.preferencesFlow,
        transferDao.observeAll(),
        transientState
    ) { prefs: PairingPreferences, history: List<TransferRecordEntity>, local: LocalTransientState ->
        val effectiveInput = if (local.pinInputInitialized) local.pinInput else prefs.activePin
        ShareUiState(
            activePin = prefs.activePin,
            pinInput = effectiveInput,
            recentPins = prefs.recentPins,
            connectionState = if (prefs.activePin.isBlank()) ConnectionState.DISCONNECTED else local.connectionState,
            connectionMessage = local.connectionMessage,
            instantShareEnabled = prefs.instantShareEnabled,
            autoSendWhatsAppDownloads = prefs.autoSendWhatsAppDownloads,
            transferHistory = history,
            stagedBatch = local.stagedBatch,
            scannedChatItems = local.scannedChatItems,
            scannedAccountSlot = local.scannedAccountSlot,
            whatsAppCapturedItems = local.whatsAppCapturedItems,
            whatsAppBundleAsZip = local.whatsAppBundleAsZip,
            showWhatsAppCaptureSheet = local.showWhatsAppCaptureSheet,
            isStagingFiles = local.isStagingFiles,
            isBundlingZip = local.isBundlingZip,
            isCheckingUpdate = local.isCheckingUpdate,
            isDownloadingUpdate = local.isDownloadingUpdate,
            updateDownloadProgress = local.updateDownloadProgress,
            availableUpdate = local.availableUpdate,
            snackbarMessage = local.snackbarMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ShareUiState()
    )

    init {
        startHeartbeatMonitor()
        observePendingShareQueue()
        UpdateCheckWorker.schedulePeriodic(application)
        checkForAppUpdate(userInitiated = false)
    }

    fun handleUpdateNotificationIntent(intent: Intent?) {
        val update = UpdateNotifier.extractUpdateFromIntent(intent) ?: return
        if (UpdateChecker.isNewerVersion(
                remoteCode = update.versionCode,
                remoteName = update.versionName,
                currentCode = BuildConfig.VERSION_CODE,
                currentName = BuildConfig.VERSION_NAME
            )
        ) {
            transientState.update { it.copy(availableUpdate = update) }
            if (intent?.getBooleanExtra(UpdateNotifier.EXTRA_AUTO_START_UPDATE, false) == true) {
                downloadAndInstallAppUpdate(update)
            }
        }
    }

    fun checkForAppUpdate(userInitiated: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!userInitiated && now - lastAutoUpdateCheckMs < AUTO_UPDATE_COOLDOWN_MS) {
            return
        }
        if (transientState.value.isCheckingUpdate || transientState.value.isDownloadingUpdate) return
        lastAutoUpdateCheckMs = now

        viewModelScope.launch {
            transientState.update { it.copy(isCheckingUpdate = true) }
            val result = updateChecker.checkForUpdateResult(preferFresh = userInitiated)
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    UpdateNotifier.notifyIfNewUpdate(
                        context = getApplication(),
                        update = result.info,
                        forceNotify = userInitiated
                    )
                    transientState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = result.info
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    transientState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            snackbarMessage = if (userInitiated) {
                                "Share2YV v${BuildConfig.VERSION_NAME} is up to date."
                            } else {
                                it.snackbarMessage
                            }
                        )
                    }
                }
                is UpdateCheckResult.Error -> {
                    transientState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            snackbarMessage = if (userInitiated) result.reason else it.snackbarMessage
                        )
                    }
                }
            }
        }
    }

    fun downloadAndInstallAppUpdate(update: AppUpdateInfo) {
        if (transientState.value.isDownloadingUpdate) return
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            transientState.update {
                it.copy(
                    isDownloadingUpdate = true,
                    updateDownloadProgress = 0f,
                    pendingApkInstallPath = null
                )
            }
            when (
                val result = UpdateInstaller.downloadUpdateApk(
                    context = appContext,
                    apkUrl = update.apkUrl,
                    versionName = update.versionName,
                    onProgress = { progress ->
                        transientState.update { it.copy(updateDownloadProgress = progress) }
                    }
                )
            ) {
                is UpdateDownloadResult.Downloaded -> {
                    transientState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            updateDownloadProgress = null
                        )
                    }
                    val launched = UpdateInstaller.launchApkInstaller(appContext, result.apkFile)
                    if (!launched) {
                        transientState.update {
                            it.copy(
                                pendingApkInstallPath = result.apkFile.absolutePath,
                                snackbarMessage = "Enable 'Allow from this source' to install Share2YV update."
                            )
                        }
                    }
                }
                is UpdateDownloadResult.Failed -> {
                    transientState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            updateDownloadProgress = null,
                            snackbarMessage = result.reason
                        )
                    }
                }
            }
        }
    }

    fun retryPendingApkInstallIfPermitted() {
        val path = transientState.value.pendingApkInstallPath ?: return
        val appContext = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        ) {
            return
        }
        val apkFile = File(path)
        transientState.update { it.copy(pendingApkInstallPath = null) }
        if (apkFile.exists()) {
            UpdateInstaller.launchApkInstaller(appContext, apkFile)
        }
    }

    fun dismissAppUpdateDialog() {
        if (transientState.value.isDownloadingUpdate) return
        transientState.update { it.copy(availableUpdate = null, updateDownloadProgress = null) }
    }

    override fun onCleared() {
        super.onCleared()
        whatsAppSessionPool.destroyAll()
    }

    private fun observePendingShareQueue() {
        viewModelScope.launch {
            PendingShareQueue.pendingItems.collect { items ->
                if (items.isNotEmpty()) {
                    val consumed = PendingShareQueue.consume()
                    if (consumed.isNotEmpty()) {
                        transientState.update {
                            it.copy(
                                stagedBatch = StagedShareBatch(
                                    items = consumed,
                                    bundleAsZip = false
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun startHeartbeatMonitor() {
        viewModelScope.launch {
            var lastCheckedPin = ""
            pinStore.preferencesFlow.collect { prefs ->
                val pin = prefs.activePin
                if (pin.isBlank()) {
                    lastCheckedPin = ""
                    transientState.update {
                        it.copy(
                            connectionState = ConnectionState.DISCONNECTED,
                            connectionMessage = null
                        )
                    }
                } else if (pin != lastCheckedPin) {
                    lastCheckedPin = pin
                    performHeartbeatCheck(pin)
                }
            }
        }

        viewModelScope.launch {
            while (isActive) {
                delay(HEARTBEAT_INTERVAL_MS)
                val pin = uiState.value.activePin
                if (PinParser.isValidPin(pin)) {
                    performHeartbeatCheck(pin, showCheckingIndicator = false)
                }
            }
        }
    }

    fun onPinInputChanged(raw: String) {
        val normalized = PinParser.normalize(raw)
        transientState.update {
            it.copy(pinInput = normalized, pinInputInitialized = true)
        }
    }

    fun pairWithEnteredPin() {
        val candidate = PinParser.normalize(uiState.value.pinInput)
        if (!PinParser.isValidPin(candidate)) {
            showSnackbar("Enter a valid 6-character alphanumeric Desktop PIN.")
            return
        }
        pairPin(candidate)
    }

    fun pairFromQrPayload(rawQr: String): Boolean {
        val extracted = PinParser.extractPin(rawQr) ?: return false
        pairPin(extracted)
        showSnackbar("Paired with Desktop $extracted")
        return true
    }

    fun pairPin(pin: String) {
        val normalized = PinParser.normalize(pin)
        if (!PinParser.isValidPin(normalized)) return

        viewModelScope.launch {
            transientState.update {
                it.copy(
                    pinInput = normalized,
                    pinInputInitialized = true,
                    connectionState = ConnectionState.CHECKING,
                    connectionMessage = null
                )
            }
            pinStore.savePairedPin(normalized)
            performHeartbeatCheck(normalized)
        }
    }

    fun refreshHeartbeat() {
        val pin = uiState.value.activePin
        if (!PinParser.isValidPin(pin)) return
        viewModelScope.launch {
            performHeartbeatCheck(pin)
        }
    }

    private suspend fun performHeartbeatCheck(pin: String, showCheckingIndicator: Boolean = true) {
        if (showCheckingIndicator) {
            transientState.update { it.copy(connectionState = ConnectionState.CHECKING) }
        }
        when (val result = uploadRepository.checkDesktopSession(pin)) {
            is DesktopHeartbeatResult.Connected -> {
                transientState.update {
                    it.copy(
                        connectionState = ConnectionState.CONNECTED,
                        connectionMessage = null
                    )
                }
            }
            is DesktopHeartbeatResult.Offline -> {
                transientState.update {
                    it.copy(
                        connectionState = ConnectionState.UNREACHABLE,
                        connectionMessage = result.reason
                    )
                }
            }
            is DesktopHeartbeatResult.NetworkError -> {
                transientState.update {
                    it.copy(
                        connectionState = ConnectionState.UNREACHABLE,
                        connectionMessage = result.message
                    )
                }
            }
        }
    }

    fun setInstantShareEnabled(enabled: Boolean) {
        viewModelScope.launch {
            pinStore.setInstantShareEnabled(enabled)
        }
    }

    fun stagePickedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            transientState.update { it.copy(isStagingFiles = true) }
            val staged = uris.mapNotNull { ShareStagingHelper.stageUri(appContext, it) }
            if (staged.isEmpty()) {
                transientState.update {
                    it.copy(
                        isStagingFiles = false,
                        snackbarMessage = "Selected files could not be opened."
                    )
                }
            } else {
                val state = uiState.value
                if (state.instantShareEnabled && PinParser.isValidPin(state.activePin)) {
                    transientState.update { it.copy(isStagingFiles = false) }
                    enqueueUploads(staged, state.activePin)
                    showSnackbar("Sending ${staged.size} file(s) to Desktop ${state.activePin}")
                } else {
                    transientState.update {
                        it.copy(
                            isStagingFiles = false,
                            stagedBatch = StagedShareBatch(
                                items = staged,
                                bundleAsZip = false
                            )
                        )
                    }
                }
            }
        }
    }

    fun toggleBundleAsZip(enabled: Boolean) {
        transientState.update { state ->
            val current = state.stagedBatch ?: return@update state
            state.copy(stagedBatch = current.copy(bundleAsZip = enabled))
        }
    }

    fun removeStagedItem(itemId: String) {
        transientState.update { state ->
            val current = state.stagedBatch ?: return@update state
            val removed = current.items.firstOrNull { it.id == itemId }
            removed?.let { File(it.localFilePath).delete() }
            val remaining = current.items.filterNot { it.id == itemId }
            if (remaining.isEmpty()) {
                state.copy(stagedBatch = null)
            } else {
                state.copy(
                    stagedBatch = current.copy(
                        items = remaining,
                        bundleAsZip = if (remaining.size < 2) false else current.bundleAsZip
                    )
                )
            }
        }
    }

    fun dismissStagedBatch() {
        val current = transientState.value.stagedBatch
        current?.items?.forEach { File(it.localFilePath).delete() }
        transientState.update { it.copy(stagedBatch = null) }
    }

    fun confirmSendStagedBatch() {
        val batch = transientState.value.stagedBatch ?: return
        val pin = uiState.value.activePin
        if (!PinParser.isValidPin(pin)) {
            showSnackbar("Pair your 6-character Desktop PIN first.")
            return
        }

        val appContext = getApplication<Application>()
        viewModelScope.launch {
            val itemsToUpload = if (batch.bundleAsZip && batch.items.size >= 2) {
                transientState.update { it.copy(isBundlingZip = true) }
                val zipped = runCatching {
                    ShareStagingHelper.bundleAsZip(appContext, batch.items)
                }.getOrNull()
                transientState.update { it.copy(isBundlingZip = false) }
                if (zipped != null) listOf(zipped) else batch.items
            } else {
                batch.items
            }

            transientState.update { it.copy(stagedBatch = null) }
            enqueueUploads(itemsToUpload, pin)
        }
    }

    fun sendClipboardText(clipboardText: String?) {
        val text = clipboardText?.trim().orEmpty()
        if (text.isBlank()) {
            showSnackbar("Clipboard has no text to send.")
            return
        }
        val pin = uiState.value.activePin
        if (!PinParser.isValidPin(pin)) {
            showSnackbar("Pair your 6-character Desktop PIN before pushing clipboard text.")
            return
        }

        val appContext = getApplication<Application>()
        viewModelScope.launch {
            val note = ShareStagingHelper.stageTextNote(appContext, text)
            enqueueUploads(listOf(note), pin)
            showSnackbar("Sending ${note.displayName} to Desktop $pin")
        }
    }

    fun onWhatsAppChatItemsScanned(accountSlot: Int, items: List<ChatSelectableItem>, append: Boolean = false) {
        transientState.update { state ->
            val merged = if (append && state.scannedAccountSlot == accountSlot && state.scannedChatItems.isNotEmpty()) {
                val byId = linkedMapOf<String, ChatSelectableItem>()
                items.forEach { byId[it.id] = it }
                state.scannedChatItems.forEach { byId.putIfAbsent(it.id, it) }
                byId.values.toList()
            } else {
                items
            }
            state.copy(
                scannedChatItems = merged,
                scannedAccountSlot = accountSlot
            )
        }
    }

    fun dismissChatSelectSheet() {
        transientState.update { it.copy(scannedChatItems = emptyList()) }
    }

    fun prepareChatSelectionBatch(expectedCount: Int, bundleAsZip: Boolean) {
        transientState.update { it.copy(scannedChatItems = emptyList()) }
        pendingZipFlushJob?.cancel()
        pendingZipCaptures.clear()
        if (bundleAsZip && expectedCount >= 2) {
            pendingZipExpectedCount = expectedCount
            scheduleZipFlushTimeout()
        } else {
            pendingZipExpectedCount = 0
        }
    }

    private fun scheduleZipFlushTimeout() {
        pendingZipFlushJob?.cancel()
        pendingZipFlushJob = viewModelScope.launch {
            delay(30_000L)
            flushPendingZipCaptures()
        }
    }

    private suspend fun flushPendingZipCaptures() {
        pendingZipFlushJob?.cancel()
        pendingZipFlushJob = null
        pendingZipExpectedCount = 0
        val captured = pendingZipCaptures.toList()
        pendingZipCaptures.clear()
        if (captured.isEmpty()) return

        val pin = uiState.value.activePin
        if (!PinParser.isValidPin(pin)) {
            transientState.update { local ->
                local.copy(
                    whatsAppCapturedItems = local.whatsAppCapturedItems + captured,
                    whatsAppBundleAsZip = true,
                    showWhatsAppCaptureSheet = true,
                    snackbarMessage = "Pair your Desktop PIN first to send ${captured.size} bundled file(s)."
                )
            }
            return
        }
        val appContext = getApplication<Application>()
        val staged = captured.map { c ->
            StagedFileItem(
                id = c.id,
                displayName = c.fileName,
                mimeType = c.mimeType,
                sizeBytes = c.sizeBytes,
                localFilePath = c.localFilePath
            )
        }
        val toUpload = if (staged.size >= 2) {
            val zipped = runCatching { ShareStagingHelper.bundleAsZip(appContext, staged) }.getOrNull()
            if (zipped != null) listOf(zipped) else staged
        } else {
            staged
        }
        enqueueUploads(toUpload, pin)
        showSnackbar("Sending ${toUpload.first().displayName} (${captured.size} files) to Desktop $pin")
    }

    fun onWhatsAppBlobCaptured(capture: WhatsAppBlobCapture) {
        val state = uiState.value
        if (pendingZipExpectedCount > 0) {
            pendingZipCaptures.add(capture)
            if (pendingZipCaptures.size >= pendingZipExpectedCount) {
                viewModelScope.launch { flushPendingZipCaptures() }
            } else {
                scheduleZipFlushTimeout()
            }
            return
        }

        if (state.autoSendWhatsAppDownloads && PinParser.isValidPin(state.activePin)) {
            viewModelScope.launch {
                val item = StagedFileItem(
                    id = capture.id,
                    displayName = capture.fileName,
                    mimeType = capture.mimeType,
                    sizeBytes = capture.sizeBytes,
                    localFilePath = capture.localFilePath
                )
                enqueueUploads(listOf(item), state.activePin)
                showSnackbar("Sending ${capture.fileName} to Desktop ${state.activePin}")
            }
        } else {
            transientState.update { local ->
                val updated = local.whatsAppCapturedItems + capture
                local.copy(
                    whatsAppCapturedItems = updated,
                    showWhatsAppCaptureSheet = true
                )
            }
        }
    }

    fun openWhatsAppCaptureSheet() {
        if (transientState.value.whatsAppCapturedItems.isNotEmpty()) {
            transientState.update { it.copy(showWhatsAppCaptureSheet = true) }
        }
    }

    fun minimizeWhatsAppCaptureSheet() {
        transientState.update { it.copy(showWhatsAppCaptureSheet = false) }
    }

    fun removeWhatsAppCapturedItem(id: String) {
        transientState.update { local ->
            val removed = local.whatsAppCapturedItems.firstOrNull { it.id == id }
            removed?.let { File(it.localFilePath).delete() }
            val remaining = local.whatsAppCapturedItems.filterNot { it.id == id }
            local.copy(
                whatsAppCapturedItems = remaining,
                whatsAppBundleAsZip = if (remaining.size < 2) false else local.whatsAppBundleAsZip,
                showWhatsAppCaptureSheet = remaining.isNotEmpty() && local.showWhatsAppCaptureSheet
            )
        }
    }

    fun toggleWhatsAppBundleZip(enabled: Boolean) {
        transientState.update { it.copy(whatsAppBundleAsZip = enabled) }
    }

    fun confirmSendWhatsAppBatch() {
        val items = transientState.value.whatsAppCapturedItems
        if (items.isEmpty()) return
        val pin = uiState.value.activePin
        if (!PinParser.isValidPin(pin)) {
            showSnackbar("Pair your Desktop PIN first on the Send to Desktop tab.")
            return
        }
        val bundleZip = transientState.value.whatsAppBundleAsZip && items.size >= 2
        val appContext = getApplication<Application>()

        viewModelScope.launch {
            val staged = items.map { capture ->
                StagedFileItem(
                    id = capture.id,
                    displayName = capture.fileName,
                    mimeType = capture.mimeType,
                    sizeBytes = capture.sizeBytes,
                    localFilePath = capture.localFilePath
                )
            }

            val toUpload = if (bundleZip) {
                transientState.update { it.copy(isBundlingZip = true) }
                val zipped = runCatching { ShareStagingHelper.bundleAsZip(appContext, staged) }.getOrNull()
                transientState.update { it.copy(isBundlingZip = false) }
                if (zipped != null) listOf(zipped) else staged
            } else {
                staged
            }

            transientState.update {
                it.copy(
                    whatsAppCapturedItems = emptyList(),
                    whatsAppBundleAsZip = false,
                    showWhatsAppCaptureSheet = false
                )
            }
            enqueueUploads(toUpload, pin)
            showSnackbar("Uploading ${toUpload.size} item(s) to Desktop $pin")
        }
    }

    fun dismissWhatsAppBatch() {
        val items = transientState.value.whatsAppCapturedItems
        items.forEach { File(it.localFilePath).delete() }
        transientState.update {
            it.copy(
                whatsAppCapturedItems = emptyList(),
                whatsAppBundleAsZip = false,
                showWhatsAppCaptureSheet = false
            )
        }
    }

    fun setAutoSendWhatsAppDownloads(enabled: Boolean) {
        viewModelScope.launch {
            pinStore.setAutoSendWhatsAppDownloads(enabled)
        }
    }

    fun retryTransfer(record: TransferRecordEntity) {
        val targetPin = uiState.value.activePin.takeIf { PinParser.isValidPin(it) } ?: record.targetPin
        if (!PinParser.isValidPin(targetPin)) {
            showSnackbar("Pair a valid Desktop PIN to retry.")
            return
        }
        if (!File(record.localFilePath).exists()) {
            showSnackbar("Original cached file is no longer available.")
            return
        }
        viewModelScope.launch {
            val updated = record.copy(
                targetPin = targetPin,
                status = TransferStatus.QUEUED,
                errorMessage = null
            )
            transferDao.insertOrReplace(updated)
            UploadWorker.enqueue(
                context = getApplication(),
                transferId = updated.id,
                pin = targetPin,
                localFilePath = updated.localFilePath,
                displayName = updated.fileName,
                mimeType = updated.mimeType,
                sizeBytes = updated.sizeBytes
            )
        }
    }

    fun deleteTransferRecord(record: TransferRecordEntity) {
        viewModelScope.launch {
            transferDao.deleteById(record.id)
            runCatching { File(record.localFilePath).delete() }
        }
    }

    fun clearCompletedTransfers() {
        viewModelScope.launch {
            transferDao.deleteCompleted()
        }
    }

    fun showSnackbar(message: String) {
        transientState.update { it.copy(snackbarMessage = message) }
    }

    fun consumeSnackbar() {
        transientState.update { it.copy(snackbarMessage = null) }
    }

    private suspend fun enqueueUploads(items: List<StagedFileItem>, pin: String) {
        val appContext = getApplication<Application>()
        val now = System.currentTimeMillis()
        items.forEachIndexed { idx, item ->
            val transferId = UUID.randomUUID().toString()
            val entity = TransferRecordEntity(
                id = transferId,
                fileName = item.displayName,
                mimeType = item.mimeType,
                sizeBytes = item.sizeBytes,
                localFilePath = item.localFilePath,
                targetPin = pin,
                status = TransferStatus.QUEUED,
                createdAtEpochMs = now + idx
            )
            transferDao.insertOrReplace(entity)
            UploadWorker.enqueue(
                context = appContext,
                transferId = transferId,
                pin = pin,
                localFilePath = item.localFilePath,
                displayName = item.displayName,
                mimeType = item.mimeType,
                sizeBytes = item.sizeBytes
            )
        }
    }

    private companion object {
        const val HEARTBEAT_INTERVAL_MS = 12_000L
        const val AUTO_UPDATE_COOLDOWN_MS = 30_000L
    }
}
