package `in`.share.yourview.webview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class WhatsAppBlobCapture(
    val id: String = UUID.randomUUID().toString(),
    val accountIndex: Int,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localFilePath: String
)

data class ChatSelectableItem(
    val id: String,
    val kind: String,
    val title: String,
    val subtitle: String,
    val blobUrl: String?,
    val docIndex: Int?,
    val msgDataId: String? = null,
    val scrollY: Int? = null,
    val textContent: String? = null,
    val thumbnailBase64: String?
)

class BlobDownloaderBridge(
    private val context: Context,
    private val accountIndex: Int,
    private val onCaptured: (WhatsAppBlobCapture) -> Unit,
    private val onChatItemsScanned: (List<ChatSelectableItem>, Boolean) -> Unit = { _, _ -> },
    private val onChatPaneStateChanged: (hasOpenChat: Boolean, showingChatList: Boolean) -> Unit = { _, _ -> },
    private val onExternalUrl: (String) -> Unit = {},
    private val onSessionStorageSnapshot: (jsonPayload: String, isLoggedIn: Boolean) -> Unit = { _, _ -> },
    private val onSessionStorageCleared: () -> Unit = {},
    private val onError: (String) -> Unit
) {

    private data class ActiveTransfer(
        val file: File,
        val output: BufferedOutputStream,
        val fileName: String,
        val mimeType: String,
        var bytesWritten: Long = 0L
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeTransfers = ConcurrentHashMap<String, ActiveTransfer>()

    private fun blobDir(): File {
        return File(context.cacheDir, "wa_blobs").apply { mkdirs() }
    }

    @JavascriptInterface
    fun beginBlobTransfer(transferId: String, rawFileName: String?, rawMimeType: String?): Boolean {
        return runCatching {
            val mimeType = rawMimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: "application/octet-stream"
            val fileName = resolveFileName(rawFileName, mimeType)
            val destFile = File(blobDir(), "${UUID.randomUUID()}_$fileName")
            val stream = BufferedOutputStream(FileOutputStream(destFile), 64 * 1024)
            activeTransfers[transferId] = ActiveTransfer(
                file = destFile,
                output = stream,
                fileName = fileName,
                mimeType = mimeType
            )
            true
        }.getOrElse { err ->
            notifyError("Failed to prepare WhatsApp file: ${err.localizedMessage}")
            false
        }
    }

    @JavascriptInterface
    fun appendBlobChunk(transferId: String, base64Chunk: String): Boolean {
        val transfer = activeTransfers[transferId] ?: return false
        return runCatching {
            if (base64Chunk.isNotEmpty()) {
                val decoded = Base64.decode(base64Chunk, Base64.DEFAULT)
                transfer.output.write(decoded)
                transfer.bytesWritten += decoded.size
            }
            true
        }.getOrElse { err ->
            cancelBlobTransfer(transferId)
            notifyError("Failed reading WhatsApp stream: ${err.localizedMessage}")
            false
        }
    }

    @JavascriptInterface
    fun finishBlobTransfer(transferId: String) {
        val transfer = activeTransfers.remove(transferId) ?: return
        runCatching {
            transfer.output.flush()
            transfer.output.close()
            val capture = WhatsAppBlobCapture(
                accountIndex = accountIndex,
                fileName = transfer.fileName,
                mimeType = transfer.mimeType,
                sizeBytes = transfer.file.length(),
                localFilePath = transfer.file.absolutePath
            )
            mainHandler.post { onCaptured(capture) }
        }.onFailure { err ->
            transfer.file.delete()
            notifyError("Failed finalizing WhatsApp download: ${err.localizedMessage}")
        }
    }

    @JavascriptInterface
    fun cancelBlobTransfer(transferId: String) {
        val transfer = activeTransfers.remove(transferId) ?: return
        runCatching { transfer.output.close() }
        transfer.file.delete()
    }

    @JavascriptInterface
    fun onChatLayoutChanged(hasOpenChat: Boolean, showingChatList: Boolean) {
        mainHandler.post { onChatPaneStateChanged(hasOpenChat, showingChatList) }
    }

    @JavascriptInterface
    fun onChatItemsScanned(jsonPayload: String, append: Boolean) {
        val parsed = runCatching {
            val arr = JSONArray(jsonPayload)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val kind = obj.optString("kind", "file")
                    val title = obj.optString("title").ifBlank { "WhatsApp Item" }
                    val subtitle = obj.optString("subtitle")
                    val blobUrl = obj.optString("blobUrl").takeIf { it.isNotBlank() }
                    val docIdx = if (obj.has("docIndex") && !obj.isNull("docIndex")) {
                        obj.optInt("docIndex", -1).takeIf { it >= 0 }
                    } else null
                    val msgDataId = obj.optString("msgDataId").takeIf { it.isNotBlank() }
                    val scrollY = if (obj.has("scrollY") && !obj.isNull("scrollY")) {
                        obj.optInt("scrollY", -1).takeIf { it >= 0 }
                    } else null
                    val textContent = obj.optString("textContent").takeIf { it.isNotBlank() }
                    val thumb = obj.optString("thumbnail").takeIf { it.isNotBlank() }
                    add(
                        ChatSelectableItem(
                            id = id,
                            kind = kind,
                            title = title,
                            subtitle = subtitle,
                            blobUrl = blobUrl,
                            docIndex = docIdx,
                            msgDataId = msgDataId,
                            scrollY = scrollY,
                            textContent = textContent,
                            thumbnailBase64 = thumb
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        mainHandler.post { onChatItemsScanned(parsed, append) }
    }

    @JavascriptInterface
    fun openExternalUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        mainHandler.post { onExternalUrl(clean) }
    }

    @JavascriptInterface
    fun onSessionStorageSnapshot(jsonPayload: String, isLoggedIn: Boolean) {
        mainHandler.post { onSessionStorageSnapshot(jsonPayload, isLoggedIn) }
    }

    @JavascriptInterface
    fun onSessionStorageCleared() {
        mainHandler.post { onSessionStorageCleared() }
    }

    @JavascriptInterface
    fun onCaptureError(message: String) {
        notifyError(message.ifBlank { "Unable to capture WhatsApp Web file." })
    }

    private fun notifyError(message: String) {
        mainHandler.post { onError(message) }
    }

    private fun resolveFileName(rawName: String?, mimeType: String): String {
        val cleaned = rawName
            ?.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            ?.trim()
            .orEmpty()
        if (cleaned.isNotBlank() && cleaned.contains('.')) {
            return cleaned
        }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val base = cleaned.ifBlank { "wa_media_$stamp" }
        return "$base.$ext"
    }

    companion object {
        const val JS_INTERFACE_NAME = "AndroidDocBridge"

        fun buildBridgeCallForUrl(blobUrl: String, fileName: String?, mimeType: String?): String {
            val safeUrl = escapeJs(blobUrl)
            val safeName = escapeJs(fileName.orEmpty())
            val safeMime = escapeJs(mimeType.orEmpty())
            return "window.__yvFetchAndBridgeBlob && window.__yvFetchAndBridgeBlob('$safeUrl', '$safeName', '$safeMime');"
        }

        fun buildResponsiveModeScript(autoFit: Boolean): String {
            return "window.__yvSetAutoFit && window.__yvSetAutoFit($autoFit);"
        }

        fun buildShowChatListScript(): String {
            return "window.__yvShowChatList && window.__yvShowChatList();"
        }

        fun buildScanChatMediaScript(): String {
            return "window.__yvCollectChatItems && window.__yvCollectChatItems(false);"
        }

        fun buildScanOlderChatMediaScript(): String {
            return "window.__yvScanOlderChatItems && window.__yvScanOlderChatItems();"
        }

        fun buildTriggerDocDownloadScript(
            docIndex: Int?,
            msgDataId: String?,
            scrollY: Int? = null,
            docTitle: String? = null
        ): String {
            val safeId = escapeJs(msgDataId.orEmpty())
            val safeTitle = escapeJs(docTitle.orEmpty())
            val idxVal = docIndex ?: -1
            val syVal = scrollY ?: -1
            return "window.__yvTriggerDocDownload && window.__yvTriggerDocDownload($idxVal, '$safeId', $syVal, '$safeTitle');"
        }

        fun buildCaptureSessionSnapshotScript(): String {
            return "window.__yvCaptureSessionSnapshot && window.__yvCaptureSessionSnapshot(true);"
        }

        fun buildDocumentStartLocalStorageScript(localStorageMap: Map<String, String>): String {
            if (localStorageMap.isEmpty()) return ""
            val mapJson = Json.encodeToString(localStorageMap)
            val quotedJson = Json.encodeToString(mapJson)
            return """
                (function() {
                    try {
                        if (window.name === '__yvLoggedOut') return;
                        if (window.location && window.location.origin && window.location.origin !== 'https://web.whatsapp.com') return;
                        if (!window.localStorage) return;
                        var cached = JSON.parse($quotedJson);
                        if (!cached || typeof cached !== 'object') return;
                        var authKeys = ['WASecretBundle', 'WAToken1', 'WAToken2', 'WANoiseInfo', 'last-wid-md'];
                        var cacheHasAuth = false;
                        var liveHasAuth = false;
                        for (var i = 0; i < authKeys.length; i++) {
                            var ak = authKeys[i];
                            if (cached[ak]) cacheHasAuth = true;
                            if (window.localStorage.getItem(ak)) liveHasAuth = true;
                        }
                        var keys = Object.keys(cached);
                        for (var j = 0; j < keys.length; j++) {
                            var k = keys[j];
                            var val = cached[k];
                            if (typeof val === 'string') {
                                if ((cacheHasAuth && !liveHasAuth) || window.localStorage.getItem(k) === null) {
                                    window.localStorage.setItem(k, val);
                                }
                            }
                        }
                        window.__yvRestoredFromCache = true;
                    } catch (e) {}
                })();
            """.trimIndent()
        }

        fun buildFallbackRestoreLocalStorageScript(localStorageMap: Map<String, String>): String {
            if (localStorageMap.isEmpty()) return ""
            val mapJson = Json.encodeToString(localStorageMap)
            val quotedJson = Json.encodeToString(mapJson)
            return """
                (function() {
                    try {
                        if (window.name === '__yvLoggedOut') return;
                        if (window.location && window.location.origin && window.location.origin !== 'https://web.whatsapp.com') return;
                        if (!window.localStorage) return;
                        var cached = JSON.parse($quotedJson);
                        if (!cached || typeof cached !== 'object') return;
                        var authKeys = ['WASecretBundle', 'WAToken1', 'WAToken2', 'WANoiseInfo', 'last-wid-md'];
                        var cacheHasAuth = false;
                        var liveHasAuth = false;
                        for (var i = 0; i < authKeys.length; i++) {
                            var ak = authKeys[i];
                            if (cached[ak]) cacheHasAuth = true;
                            if (window.localStorage.getItem(ak)) liveHasAuth = true;
                        }
                        var restoredAuth = false;
                        var keys = Object.keys(cached);
                        for (var j = 0; j < keys.length; j++) {
                            var k = keys[j];
                            var val = cached[k];
                            if (typeof val === 'string') {
                                if ((cacheHasAuth && !liveHasAuth) || window.localStorage.getItem(k) === null) {
                                    window.localStorage.setItem(k, val);
                                    if (authKeys.indexOf(k) >= 0) restoredAuth = true;
                                }
                            }
                        }
                        window.__yvRestoredFromCache = true;
                        if (restoredAuth && !liveHasAuth && !window.__yvReloadedAfterStorageRestore && !document.querySelector('#pane-side, #main')) {
                            window.__yvReloadedAfterStorageRestore = true;
                            setTimeout(function() {
                                if (!document.querySelector('#pane-side, #main')) {
                                    window.location.reload();
                                }
                            }, 120);
                        }
                    } catch (e) {}
                })();
            """.trimIndent()
        }

        private fun escapeJs(value: String): String {
            return value
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "")
                .replace("\r", "")
        }

        /**
         * Lightweight, zero-thrash bridge injected into WhatsApp Web:
         * - Tracks blob metadata and keeps only download-targeted blobs alive until fetched
         * - Hooks programmatic <a download>.click(), window.open(blob:...), and DOM clicks
         * - Scans active chat media blobs without disturbing WhatsApp's encrypted message sync
         * - Uses debounced one-time pane tagging + CSS attribute selectors for smooth mobile adaptation
         */
        val BRIDGE_JS_SCRIPT: String = """
            (function() {
                function isLoggedInWorkspacePresent() {
                    return !!(document.querySelector('#pane-side') || document.querySelector('#main'));
                }

                function hasAuthLocalStorageKeys() {
                    try {
                        if (!window.localStorage) return false;
                        return !!(
                            window.localStorage.getItem('WASecretBundle') ||
                            window.localStorage.getItem('WAToken1') ||
                            window.localStorage.getItem('WAToken2') ||
                            window.localStorage.getItem('WANoiseInfo') ||
                            window.localStorage.getItem('last-wid-md')
                        );
                    } catch (e) {
                        return false;
                    }
                }

                function captureSessionSnapshot(force) {
                    try {
                        if (!window.$JS_INTERFACE_NAME || !window.localStorage) return;
                        var now = Date.now();
                        if (!force && window.__yvLastSessionCaptureMs && (now - window.__yvLastSessionCaptureMs) < 400) {
                            return;
                        }
                        window.__yvLastSessionCaptureMs = now;
                        var loggedIn = !!(isLoggedInWorkspacePresent() || hasAuthLocalStorageKeys());
                        if (loggedIn) {
                            window.__yvWasLoggedInEver = true;
                            if (window.name === '__yvLoggedOut') {
                                window.name = '';
                            }
                        }
                        var data = {};
                        for (var i = 0; i < window.localStorage.length; i++) {
                            var key = window.localStorage.key(i);
                            if (!key) continue;
                            var val = window.localStorage.getItem(key);
                            if (typeof val === 'string' && val.length <= 524288) {
                                data[key] = val;
                            }
                        }
                        window.$JS_INTERFACE_NAME.onSessionStorageSnapshot(JSON.stringify(data), loggedIn);
                    } catch (e) {}
                }

                window.__yvCaptureSessionSnapshot = captureSessionSnapshot;

                window.__yvEnsureBridgeObservers = function() {
                    try {
                        if (!window.__yvLayoutObserver && typeof MutationObserver !== 'undefined') {
                            window.__yvLayoutObserver = new MutationObserver(function(mutations) {
                                if (window.__yvInLayoutUpdate) return;
                                var meaningful = false;
                                for (var mi = 0; mi < mutations.length; mi++) {
                                    var m = mutations[mi];
                                    if (m.type === 'childList') {
                                        if (m.target && (m.target.id === '__yv_responsive_css' || m.target.id === '__yv_native_back_btn')) continue;
                                        var addedSelfOnly = m.addedNodes && m.addedNodes.length === 1 && m.addedNodes[0] &&
                                            (m.addedNodes[0].id === '__yv_responsive_css' || m.addedNodes[0].id === '__yv_native_back_btn');
                                        if (addedSelfOnly) continue;
                                        meaningful = true;
                                        break;
                                    }
                                    if (m.type === 'attributes') {
                                        var attr = m.attributeName || '';
                                        if (attr.indexOf('data-yv-') === 0 || attr === 'yv-mobile-fit') continue;
                                        if (m.target && (m.target === document.documentElement || m.target.id === '__yv_native_back_btn' || m.target.id === '__yv_responsive_css')) continue;
                                        meaningful = true;
                                        break;
                                    }
                                }
                                if (meaningful) {
                                    window.__yvScheduleLayoutUpdate && window.__yvScheduleLayoutUpdate();
                                }
                            });
                        }
                        if (window.__yvLayoutObserver && document.body && window.__yvObserverAttachedBody !== document.body) {
                            window.__yvObserverAttachedBody = document.body;
                            window.__yvLayoutObserver.observe(document.body, {
                                childList: true,
                                subtree: true,
                                attributes: true,
                                attributeFilter: ['class', 'style', 'hidden', 'aria-hidden']
                            });
                        }
                        if (!window.__yvResizeObserver && typeof ResizeObserver !== 'undefined' && document.documentElement) {
                            window.__yvResizeObserver = new ResizeObserver(function() {
                                window.__yvScheduleLayoutUpdate && window.__yvScheduleLayoutUpdate();
                            });
                            window.__yvResizeObserver.observe(document.documentElement);
                        }
                    } catch (e) {}
                };

                if (window.__yvBridgeInstalled) {
                    window.__yvEnsureBridgeObservers();
                    window.__yvScheduleLayoutUpdate && window.__yvScheduleLayoutUpdate();
                    return;
                }
                window.__yvBridgeInstalled = true;
                window.__yvBlobMeta = window.__yvBlobMeta || {};
                window.__yvProtectedBlobs = window.__yvProtectedBlobs || {};
                window.__yvAutoFit = true;
                window.__yvForceChatList = false;
                window.__yvPreferSubOverMain = false;
                window.__yvLastNonPaneSub = false;
                window.__yvLastMainPresent = false;
                window.__yvLastChatClickMs = 0;
                window.__yvLastNotifiedLayoutKey = '';
                window.__yvLayoutTimer = null;
                window.__yvBlobEventSeq = window.__yvBlobEventSeq || 0;
                window.__yvDocIdxSeq = window.__yvDocIdxSeq || 1;

                // Prevent QR code / Link-with-phone-number reset when shifting between apps on the same phone
                try {
                    var origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden') ||
                        Object.getOwnPropertyDescriptor(HTMLDocument.prototype, 'hidden');
                    var origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState') ||
                        Object.getOwnPropertyDescriptor(HTMLDocument.prototype, 'visibilityState');

                    if (origHiddenDesc && origHiddenDesc.get) {
                        Object.defineProperty(document, 'hidden', {
                            configurable: true,
                            get: function() {
                                if (!isLoggedInWorkspacePresent()) return false;
                                return origHiddenDesc.get.call(document);
                            }
                        });
                    }
                    if (origVisDesc && origVisDesc.get) {
                        Object.defineProperty(document, 'visibilityState', {
                            configurable: true,
                            get: function() {
                                if (!isLoggedInWorkspacePresent()) return 'visible';
                                return origVisDesc.get.call(document);
                            }
                        });
                    }
                    document.addEventListener('visibilitychange', function(ev) {
                        if (origVisDesc && origVisDesc.get && origVisDesc.get.call(document) === 'hidden') {
                            captureSessionSnapshot(true);
                        }
                        if (!isLoggedInWorkspacePresent()) {
                            ev.stopImmediatePropagation();
                        }
                    }, true);
                    window.addEventListener('pagehide', function(ev) {
                        captureSessionSnapshot(true);
                        if (!isLoggedInWorkspacePresent()) {
                            ev.stopImmediatePropagation();
                        }
                    }, true);
                    window.addEventListener('blur', function(ev) {
                        if (!isLoggedInWorkspacePresent()) {
                            ev.stopImmediatePropagation();
                        }
                    }, true);
                } catch (e) {}

                if (!window.__yvStorageHooked && typeof Storage !== 'undefined' && Storage.prototype) {
                    window.__yvStorageHooked = true;
                    try {
                        var origSetItem = Storage.prototype.setItem;
                        var origRemoveItem = Storage.prototype.removeItem;
                        var origClear = Storage.prototype.clear;
                        var scheduleSnapshot = function() {
                            if (window.__yvSessionClearTimer) {
                                clearTimeout(window.__yvSessionClearTimer);
                                window.__yvSessionClearTimer = null;
                            }
                            if (window.__yvSessionSaveTimer) clearTimeout(window.__yvSessionSaveTimer);
                            window.__yvSessionSaveTimer = setTimeout(function() {
                                window.__yvSessionSaveTimer = null;
                                captureSessionSnapshot(true);
                            }, 550);
                        };
                        var scheduleClearedCheck = function() {
                            if (window.__yvSessionClearTimer) clearTimeout(window.__yvSessionClearTimer);
                            window.__yvSessionClearTimer = setTimeout(function() {
                                window.__yvSessionClearTimer = null;
                                if (!hasAuthLocalStorageKeys() && !isLoggedInWorkspacePresent()) {
                                    window.__yvWasLoggedInEver = false;
                                    window.name = '__yvLoggedOut';
                                    if (window.__yvSessionSaveTimer) clearTimeout(window.__yvSessionSaveTimer);
                                    window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onSessionStorageCleared();
                                }
                            }, 1500);
                        };
                        Storage.prototype.setItem = function(key, val) {
                            origSetItem.apply(this, arguments);
                            if (this === window.localStorage) {
                                scheduleSnapshot();
                            }
                        };
                        Storage.prototype.removeItem = function(key) {
                            var wasLogged = !!window.__yvWasLoggedInEver;
                            origRemoveItem.apply(this, arguments);
                            if (this === window.localStorage) {
                                if (wasLogged && !hasAuthLocalStorageKeys() && !isLoggedInWorkspacePresent()) {
                                    scheduleClearedCheck();
                                } else {
                                    scheduleSnapshot();
                                }
                            }
                        };
                        Storage.prototype.clear = function() {
                            var wasLogged = !!window.__yvWasLoggedInEver;
                            origClear.apply(this, arguments);
                            if (this === window.localStorage) {
                                if (wasLogged) {
                                    if (window.__yvSessionClearTimer) clearTimeout(window.__yvSessionClearTimer);
                                    window.__yvWasLoggedInEver = false;
                                    window.name = '__yvLoggedOut';
                                    if (window.__yvSessionSaveTimer) clearTimeout(window.__yvSessionSaveTimer);
                                    window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onSessionStorageCleared();
                                }
                            }
                        };
                        setInterval(function() {
                            if (isLoggedInWorkspacePresent() || hasAuthLocalStorageKeys()) {
                                captureSessionSnapshot(false);
                            }
                        }, 20000);
                    } catch (e) {}
                }

                var origCreateObjectURL = URL.createObjectURL;
                if (origCreateObjectURL) {
                    URL.createObjectURL = function(obj) {
                        var url = origCreateObjectURL.apply(this, arguments);
                        try {
                            if (obj && typeof obj.type === 'string') {
                                window.__yvBlobMeta[url] = {
                                    type: obj.type || '',
                                    size: obj.size || 0,
                                    name: obj.name || ''
                                };
                            }
                        } catch (e) {}
                        return url;
                    };
                }

                var origRevokeObjectURL = URL.revokeObjectURL;
                if (origRevokeObjectURL) {
                    URL.revokeObjectURL = function(url) {
                        if (window.__yvProtectedBlobs[url]) {
                            setTimeout(function() {
                                delete window.__yvProtectedBlobs[url];
                                try { origRevokeObjectURL.call(URL, url); } catch (e) {}
                            }, 60000);
                            return;
                        }
                        // Allow normal immediate revocation for stickers/avatars so sync never leaks memory
                        try { delete window.__yvBlobMeta[url]; } catch (e) {}
                        return origRevokeObjectURL.apply(this, arguments);
                    };
                }

                window.__yvFetchAndBridgeBlob = function(blobUrl, suggestedName, suggestedMime) {
                    if (!window.$JS_INTERFACE_NAME || !blobUrl) return;
                    window.__yvBlobEventSeq = (window.__yvBlobEventSeq || 0) + 1;
                    window.__yvProtectedBlobs[blobUrl] = true;
                    var transferId = 'tx_' + Date.now() + '_' + Math.floor(Math.random() * 100000);
                    var meta = window.__yvBlobMeta[blobUrl] || {};
                    fetch(blobUrl)
                        .then(function(resp) {
                            if (!resp.ok) throw new Error('HTTP ' + resp.status);
                            return resp.blob();
                        })
                        .then(function(blob) {
                            var mime = suggestedMime || blob.type || meta.type || 'application/octet-stream';
                            var name = suggestedName || meta.name || '';
                            var started = window.$JS_INTERFACE_NAME.beginBlobTransfer(transferId, name, mime);
                            if (!started) return;

                            var chunkSize = 262144; // 256 KB slices
                            var offset = 0;

                            function readNextSlice() {
                                if (offset >= blob.size) {
                                    window.$JS_INTERFACE_NAME.finishBlobTransfer(transferId);
                                    return;
                                }
                                var slice = blob.slice(offset, Math.min(offset + chunkSize, blob.size));
                                var reader = new FileReader();
                                reader.onloadend = function() {
                                    try {
                                        var dataUrl = reader.result || '';
                                        var commaIdx = dataUrl.indexOf(',');
                                        var b64 = commaIdx >= 0 ? dataUrl.substring(commaIdx + 1) : '';
                                        var ok = window.$JS_INTERFACE_NAME.appendBlobChunk(transferId, b64);
                                        if (!ok) return;
                                        offset += chunkSize;
                                        readNextSlice();
                                    } catch (err) {
                                        window.$JS_INTERFACE_NAME.cancelBlobTransfer(transferId);
                                        window.$JS_INTERFACE_NAME.onCaptureError(String(err));
                                    }
                                };
                                reader.onerror = function() {
                                    window.$JS_INTERFACE_NAME.cancelBlobTransfer(transferId);
                                    window.$JS_INTERFACE_NAME.onCaptureError('Failed reading WhatsApp blob slice');
                                };
                                reader.readAsDataURL(slice);
                            }

                            readNextSlice();
                        })
                        .catch(function(err) {
                            window.$JS_INTERFACE_NAME.onCaptureError('Blob read error: ' + err);
                        });
                };

                function maybeBridgeAnchorDownload(anchorEl) {
                    if (!anchorEl) return false;
                    var href = anchorEl.getAttribute('href') || anchorEl.href || '';
                    if (href.indexOf('blob:') === 0 || href.indexOf('data:') === 0) {
                        var dlName = anchorEl.download || anchorEl.getAttribute('download') || '';
                        if (dlName || href.indexOf('blob:') === 0) {
                            window.__yvFetchAndBridgeBlob(href, dlName, '');
                            return true;
                        }
                    }
                    return false;
                }

                var origAnchorClick = HTMLAnchorElement.prototype.click;
                HTMLAnchorElement.prototype.click = function() {
                    try {
                        if (maybeBridgeAnchorDownload(this)) {
                            return;
                        }
                    } catch (e) {}
                    return origAnchorClick.apply(this, arguments);
                };

                var origAnchorDispatch = HTMLAnchorElement.prototype.dispatchEvent;
                if (origAnchorDispatch) {
                    HTMLAnchorElement.prototype.dispatchEvent = function(ev) {
                        try {
                            if (ev && ev.type === 'click' && maybeBridgeAnchorDownload(this)) {
                                return false;
                            }
                        } catch (e) {}
                        return origAnchorDispatch.apply(this, arguments);
                    };
                }

                function isExternalNonWhatsAppUrl(rawUrl) {
                    if (!rawUrl || typeof rawUrl !== 'string') return false;
                    var trimmed = rawUrl.trim();
                    if (/^(tel:|mailto:|geo:|sms:)/i.test(trimmed)) return true;
                    if (!/^https?:\/\//i.test(trimmed)) return false;
                    try {
                        var host = new URL(trimmed).hostname.toLowerCase();
                        return !(host === 'whatsapp.com' || host.endsWith('.whatsapp.com') ||
                            host === 'whatsapp.net' || host.endsWith('.whatsapp.net') ||
                            host === 'fbcdn.net' || host.endsWith('.fbcdn.net'));
                    } catch (e) {
                        return false;
                    }
                }

                var origWindowOpen = window.open;
                window.open = function(url) {
                    try {
                        if (typeof url === 'string' && (url.indexOf('blob:') === 0 || url.indexOf('data:') === 0)) {
                            window.__yvFetchAndBridgeBlob(url, '', '');
                            return null;
                        }
                        if (typeof url === 'string' && isExternalNonWhatsAppUrl(url) && window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.openExternalUrl) {
                            window.$JS_INTERFACE_NAME.openExternalUrl(url);
                            return null;
                        }
                    } catch (e) {}
                    return origWindowOpen ? origWindowOpen.apply(this, arguments) : null;
                };

                document.addEventListener('click', function(ev) {
                    var anchor = ev.target && ev.target.closest ? ev.target.closest('a') : null;
                    if (!anchor) return;
                    var href = anchor.getAttribute('href') || anchor.href || '';
                    if (href.indexOf('blob:') === 0 || (href.indexOf('data:') === 0 && anchor.hasAttribute('download'))) {
                        ev.preventDefault();
                        ev.stopPropagation();
                        var dlName = anchor.download || anchor.getAttribute('download') || '';
                        window.__yvFetchAndBridgeBlob(href, dlName, '');
                        return;
                    }
                    if (isExternalNonWhatsAppUrl(href) && window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.openExternalUrl) {
                        ev.preventDefault();
                        ev.stopPropagation();
                        window.$JS_INTERFACE_NAME.openExternalUrl(href);
                    }
                }, true);

                function makeThumbDataUrl(img) {
                    try {
                        var w = img.naturalWidth || img.width || 0;
                        var h = img.naturalHeight || img.height || 0;
                        if (!w || !h) return '';
                        var maxSide = 96;
                        var scale = Math.min(maxSide / w, maxSide / h, 1);
                        var cw = Math.max(1, Math.round(w * scale));
                        var ch = Math.max(1, Math.round(h * scale));
                        var canvas = document.createElement('canvas');
                        canvas.width = cw;
                        canvas.height = ch;
                        var ctx = canvas.getContext('2d');
                        ctx.drawImage(img, 0, 0, cw, ch);
                        return canvas.toDataURL('image/jpeg', 0.65);
                    } catch (e) {
                        return '';
                    }
                }

                var docExtRe = /[\w\-. ()\[\]]+\.(pdf|docx?|xlsx?|pptx?|zip|rar|7z|tar|gz|csv|txt|rtf|odt|ods|odp|apk|json|xml|md|log|vcf|ics|mp3|wav|m4a|ogg|aac|mp4|mov|mkv|avi|svg|psd|heic|webp|exe|dmg|db)\b/i;
                var docMetaRe = /\b(?:\d+\s+pages?\s*[•·]\s*)?[A-Z0-9]{2,6}\s*[•·]\s*\d+(?:\.\d+)?\s*(?:B|kB|KB|MB|GB)\b/i;
                var nonDocBtnRe = /forward|react|emoji|smiley|reply|star|context|menu|info|option|more|chevron|down-context|tail|avatar|profile|status|close|cancel|delete|copy/i;

                function extractDocTitleFromRow(row) {
                    var titleNodes = row.querySelectorAll('[title], [aria-label]');
                    for (var t = 0; t < titleNodes.length; t++) {
                        var attrText = (titleNodes[t].getAttribute('title') || titleNodes[t].getAttribute('aria-label') || '').trim();
                        var attrMatch = attrText.match(docExtRe);
                        if (attrMatch) return attrMatch[0].trim();
                    }
                    var rawText = (row.innerText || row.textContent || '').trim();
                    var textMatch = rawText.match(docExtRe);
                    return textMatch ? textMatch[0].trim() : '';
                }

                function isRowDocumentCard(row) {
                    if (!row) return false;
                    if (extractDocTitleFromRow(row)) return true;
                    var txt = (row.innerText || row.textContent || '').trim();
                    if (docMetaRe.test(txt)) return true;
                    return !!row.querySelector('[data-icon*="document" i], [data-icon*="pdf" i], [data-testid*="document" i]');
                }

                function toClickableHtmlElement(el, stopAt) {
                    var curr = el;
                    while (curr && curr !== stopAt && curr !== document.body) {
                        if (typeof curr.click === 'function') {
                            return curr;
                        }
                        curr = curr.parentElement;
                    }
                    return (el && typeof el.click === 'function') ? el : null;
                }

                function safeClickElement(el) {
                    if (!el) return false;
                    try {
                        el.dispatchEvent(new MouseEvent('mouseover', { bubbles: true, cancelable: true, view: window }));
                        el.dispatchEvent(new MouseEvent('mouseenter', { bubbles: false, cancelable: false, view: window }));
                    } catch (e) {}
                    var clickable = toClickableHtmlElement(el, document.body);
                    if (clickable) {
                        clickable.click();
                        return true;
                    }
                    try {
                        el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
                        return true;
                    } catch (e) {}
                    return false;
                }

                function findDocClickTarget(row) {
                    if (!row) return null;
                    var dlBtn = row.querySelector('[data-icon*="download" i], [aria-label*="download" i], [title*="download" i]');
                    if (dlBtn) {
                        var dlClickable = dlBtn.closest('button, [role="button"], a, [tabindex]') || toClickableHtmlElement(dlBtn, row);
                        if (dlClickable) return dlClickable;
                    }
                    var docCard = row.querySelector('[data-testid*="document" i]');
                    if (docCard) {
                        var cardBtn = docCard.closest('button, [role="button"], a, [tabindex]') ||
                            docCard.querySelector('button, [role="button"], a') ||
                            toClickableHtmlElement(docCard, row);
                        if (cardBtn) return cardBtn;
                    }
                    var candidates = row.querySelectorAll('button, [role="button"], a, [tabindex]');
                    var docTitle = extractDocTitleFromRow(row);
                    var docShort = docTitle ? docTitle.slice(0, 18) : '';
                    for (var i = 0; i < candidates.length; i++) {
                        var c = candidates[i];
                        var label = (c.getAttribute('aria-label') || '') + ' ' + (c.getAttribute('title') || '');
                        var iconEl = c.querySelector('[data-icon]');
                        var iconName = iconEl ? (iconEl.getAttribute('data-icon') || '') : '';
                        if (/download/i.test(label) || /download/i.test(iconName)) {
                            return toClickableHtmlElement(c, row);
                        }
                        if (nonDocBtnRe.test(label) || nonDocBtnRe.test(iconName)) continue;
                        var cText = (c.innerText || c.textContent || '').trim();
                        if ((docShort && cText.indexOf(docShort) !== -1) ||
                            docMetaRe.test(cText) ||
                            /document|pdf|doc/i.test(iconName) ||
                            /document|pdf/i.test(label)) {
                            return toClickableHtmlElement(c, row);
                        }
                    }
                    // Walk upward from filename/metadata/doc-icon inside the bubble for cursor:pointer React card
                    var seedNodes = row.querySelectorAll('[title], [data-icon*="document" i], [data-icon*="pdf" i]');
                    for (var s = 0; s < seedNodes.length; s++) {
                        var sn = seedNodes[s];
                        var snTitle = sn.getAttribute('title') || '';
                        var snIcon = sn.getAttribute('data-icon') || '';
                        if ((docExtRe.test(snTitle) || /document|pdf/i.test(snIcon))) {
                            var walker = sn;
                            for (var step = 0; step < 6 && walker && walker !== row; step++) {
                                if (typeof walker.click === 'function') {
                                    var cs = window.getComputedStyle(walker);
                                    if (cs.cursor === 'pointer' || walker.getAttribute('role') === 'button' || walker.tagName === 'BUTTON') {
                                        return walker;
                                    }
                                }
                                walker = walker.parentElement;
                            }
                            var directSeed = toClickableHtmlElement(sn, row);
                            if (directSeed) return directSeed;
                        }
                    }
                    return null;
                }

                function findPreviewOverlayDownloadBtn() {
                    var dialogs = document.querySelectorAll('[role="dialog"], [data-animate-modal-popup="true"], [data-testid*="media-viewer" i]');
                    for (var i = 0; i < dialogs.length; i++) {
                        var dlg = dialogs[i];
                        if (dlg.closest && dlg.closest('#main')) continue;
                        var rect = dlg.getBoundingClientRect();
                        if (rect.width < 120 || rect.height < 120) continue;
                        var dl = dlg.querySelector('[data-icon*="download" i], [aria-label*="download" i], [title*="download" i]');
                        if (dl) return dl.closest('button, [role="button"], a') || toClickableHtmlElement(dl, dlg);
                    }
                    var fixedDl = document.querySelectorAll('body > div [data-icon*="download" i], body > div [aria-label*="download" i]');
                    for (var j = 0; j < fixedDl.length; j++) {
                        var el = fixedDl[j];
                        if (el.closest && (el.closest('#main') || el.closest('#pane-side') || el.closest('[data-yv-role="side"]'))) continue;
                        return el.closest('button, [role="button"], a') || toClickableHtmlElement(el, document.body);
                    }
                    return null;
                }

                function closePreviewOverlayIfOpen() {
                    var dialogs = document.querySelectorAll('[role="dialog"], [data-animate-modal-popup="true"], [data-testid*="media-viewer" i]');
                    for (var i = 0; i < dialogs.length; i++) {
                        var dlg = dialogs[i];
                        if (dlg.closest && dlg.closest('#main')) continue;
                        var closeBtn = dlg.querySelector('[data-icon="x"], [data-icon="close"], [data-icon*="back" i], [aria-label*="Close" i], [title*="Close" i], [aria-label*="Back" i]');
                        if (closeBtn) {
                            safeClickElement(closeBtn.closest('button, [role="button"]') || closeBtn);
                        }
                    }
                }

                window.__yvDocQueue = window.__yvDocQueue || [];
                window.__yvDocQueueRunning = false;

                function findDocTargetForJob(job) {
                    var canonical = null;
                    if (job.docIndex >= 0) {
                        var tagged = document.querySelector('[data-yv-doc-idx="' + job.docIndex + '"]');
                        if (tagged && document.body.contains(tagged)) {
                            canonical = (tagged.closest && tagged.closest('[role="row"]')) || tagged;
                        }
                    }
                    if (!canonical && job.msgDataId) {
                        var byId = document.querySelector('[data-id="' + job.msgDataId.replace(/"/g, '\\"') + '"]');
                        if (byId) {
                            canonical = (byId.closest && byId.closest('[role="row"]')) || byId;
                        }
                    }
                    if (!canonical && job.docTitle) {
                        var root = document.querySelector('#main');
                        if (root) {
                            var needle = job.docTitle.toLowerCase();
                            var rows = root.querySelectorAll('[role="row"], [data-id]');
                            for (var r = 0; r < rows.length; r++) {
                                var rCanon = (rows[r].closest && rows[r].closest('[role="row"]')) || rows[r];
                                if (!isRowDocumentCard(rCanon)) continue;
                                var rowTitle = extractDocTitleFromRow(rCanon).toLowerCase();
                                var rowTxt = (rCanon.innerText || rCanon.textContent || '').toLowerCase();
                                if ((rowTitle && rowTitle === needle) || rowTxt.indexOf(needle.slice(0, 20)) !== -1) {
                                    canonical = rCanon;
                                    break;
                                }
                            }
                        }
                    }
                    if (!canonical) return null;
                    return { canonical: canonical, target: findDocClickTarget(canonical) };
                }

                function processNextDocInQueue() {
                    if (window.__yvDocQueue.length === 0) {
                        window.__yvDocQueueRunning = false;
                        return;
                    }
                    window.__yvDocQueueRunning = true;
                    var job = window.__yvDocQueue.shift();

                    function executeClickAndAwaitBlob(match) {
                        var canonical = match.canonical;
                        var target = match.target;
                        if (!target) {
                            window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onCaptureError('Document button not found for ' + (job.docTitle || 'file'));
                            setTimeout(processNextDocInQueue, 200);
                            return;
                        }
                        try {
                            canonical.scrollIntoView && canonical.scrollIntoView({ block: 'center' });
                        } catch (e) {}
                        try {
                            canonical.dispatchEvent(new MouseEvent('mouseover', { bubbles: true, cancelable: true, view: window }));
                            canonical.dispatchEvent(new MouseEvent('mouseenter', { bubbles: false, cancelable: false, view: window }));
                        } catch (e) {}

                        var seqBefore = window.__yvBlobEventSeq || 0;
                        setTimeout(function() {
                            var hoverDl = canonical.querySelector('[data-icon*="download" i], [aria-label*="download" i], [title*="download" i]');
                            var actualTarget = hoverDl ? (hoverDl.closest('button, [role="button"], a, [tabindex]') || toClickableHtmlElement(hoverDl, canonical) || target) : target;
                            safeClickElement(actualTarget);

                            var checks = 0;
                            var overlayClicked = false;
                            function pollForBlob() {
                                if ((window.__yvBlobEventSeq || 0) > seqBefore) {
                                    if (overlayClicked) {
                                        setTimeout(closePreviewOverlayIfOpen, 150);
                                    }
                                    setTimeout(processNextDocInQueue, 240);
                                    return;
                                }
                                checks++;
                                if (!overlayClicked && checks === 3) {
                                    var overlayDl = findPreviewOverlayDownloadBtn();
                                    if (overlayDl) {
                                        overlayClicked = true;
                                        safeClickElement(overlayDl);
                                    }
                                }
                                if (checks >= 12) {
                                    if (overlayClicked) closePreviewOverlayIfOpen();
                                    window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onCaptureError('Could not auto-download "' + (job.docTitle || 'document') + '". Tap it inside chat to share.');
                                    setTimeout(processNextDocInQueue, 220);
                                    return;
                                }
                                setTimeout(pollForBlob, 180);
                            }
                            setTimeout(pollForBlob, 180);
                        }, 90);
                    }

                    var directMatch = findDocTargetForJob(job);
                    if (directMatch && directMatch.target) {
                        executeClickAndAwaitBlob(directMatch);
                        return;
                    }

                    var root = document.querySelector('#main');
                    var scroller = root ? findChatScroller(root) : null;
                    if (scroller && job.scrollY >= 0) {
                        scroller.scrollTop = job.scrollY;
                        try { scroller.dispatchEvent(new Event('scroll', { bubbles: true })); } catch (e) {}
                        setTimeout(function() {
                            var retryMatch = findDocTargetForJob(job);
                            if (retryMatch && retryMatch.target) {
                                executeClickAndAwaitBlob(retryMatch);
                            } else {
                                window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onCaptureError('Document scrolled out of memory. Tap "' + (job.docTitle || 'document') + '" in chat to send.');
                                setTimeout(processNextDocInQueue, 220);
                            }
                        }, 460);
                    } else {
                        window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onCaptureError('Document moved out of view. Scroll to it in chat and try again.');
                        setTimeout(processNextDocInQueue, 200);
                    }
                }

                window.__yvTriggerDocDownload = function(docIndex, msgDataId, scrollY, docTitle) {
                    window.__yvDocQueue.push({
                        docIndex: docIndex,
                        msgDataId: msgDataId || '',
                        scrollY: typeof scrollY === 'number' ? scrollY : -1,
                        docTitle: docTitle || ''
                    });
                    if (!window.__yvDocQueueRunning) {
                        processNextDocInQueue();
                    }
                };

                function scanVisibleChatItems(root, currentScrollY) {
                    var seenUrls = {};
                    var seenDocNodes = [];
                    var seenDocRows = [];
                    var items = [];
                    var scrollVal = typeof currentScrollY === 'number' ? Math.round(currentScrollY) : null;

                    // 1) Loaded Images, Videos, and Audio blobs in the active chat (skip PDF page preview thumbnails)
                    var mediaEls = root.querySelectorAll('img[src^="blob:"], video[src^="blob:"], audio[src^="blob:"], source[src^="blob:"]');
                    mediaEls.forEach(function(el) {
                        var src = el.getAttribute('src') || el.src || '';
                        if (!src || seenUrls[src]) return;
                        var tag = el.tagName;
                        if (tag === 'IMG') {
                            var rect = el.getBoundingClientRect();
                            if (rect.width > 0 && rect.width < 64 && rect.height < 64) return;
                            if (el.closest('header') || el.closest('[data-testid="conversation-header"]')) return;
                            var imgRow = el.closest('[data-id], [role="row"]');
                            if (isRowDocumentCard(imgRow)) return;
                        }
                        seenUrls[src] = true;
                        window.__yvProtectedBlobs[src] = true;
                        var kind = tag === 'IMG' ? 'image' : (tag === 'VIDEO' ? 'video' : 'audio');
                        var alt = (el.getAttribute('alt') || '').trim();
                        var meta = window.__yvBlobMeta[src] || {};
                        var title = alt || meta.name || (kind + '_' + (items.length + 1));
                        var thumb = (tag === 'IMG') ? makeThumbDataUrl(el) : '';
                        items.push({
                            id: 'blob_' + src,
                            kind: kind,
                            title: title,
                            subtitle: meta.type || (kind.toUpperCase() + ' in chat'),
                            blobUrl: src,
                            docIndex: null,
                            msgDataId: null,
                            scrollY: scrollVal,
                            textContent: null,
                            thumbnail: thumb
                        });
                    });

                    // 2) Document cards (PDF, DOCX, XLSX, PPT, ZIP, TXT, etc.) including cached or un-downloaded ones
                    var rows = root.querySelectorAll('[role="row"], [data-id]');
                    rows.forEach(function(row) {
                        var canonicalRow = row.closest('[role="row"]') || row;
                        if (seenDocRows.indexOf(canonicalRow) !== -1) return;
                        if (!isRowDocumentCard(canonicalRow)) {
                            var dlOnly = canonicalRow.querySelector('[data-icon*="download" i], [aria-label*="download" i], [title*="download" i]');
                            if (!dlOnly) return;
                        }
                        seenDocRows.push(canonicalRow);

                        var rowText = (canonicalRow.innerText || canonicalRow.textContent || '').trim();
                        var clickTarget = findDocClickTarget(canonicalRow);
                        if (!clickTarget || seenDocNodes.indexOf(clickTarget) !== -1) return;
                        seenDocNodes.push(clickTarget);

                        var dataIdNode = canonicalRow.hasAttribute('data-id') ? canonicalRow : canonicalRow.querySelector('[data-id]');
                        var msgDataId = dataIdNode ? (dataIdNode.getAttribute('data-id') || '') : '';
                        var existingIdx = clickTarget.getAttribute('data-yv-doc-idx');
                        var idx = existingIdx ? parseInt(existingIdx, 10) : (window.__yvDocIdxSeq++);
                        if (isNaN(idx) || idx < 0) idx = window.__yvDocIdxSeq++;
                        clickTarget.setAttribute('data-yv-doc-idx', String(idx));
                        var docTitle = extractDocTitleFromRow(canonicalRow) || ('Document_' + idx);
                        var extLabel = docTitle.indexOf('.') !== -1
                            ? docTitle.split('.').pop().toUpperCase() + ' file'
                            : 'Document';
                        var compactSub = rowText
                            .replace(docTitle, '')
                            .replace(/\bForwarded\b/gi, '')
                            .replace(/\s+/g, ' ')
                            .trim()
                            .slice(0, 60);
                        items.push({
                            id: msgDataId ? ('doc_' + msgDataId) : ('doc_' + idx + '_' + docTitle),
                            kind: 'document',
                            title: docTitle,
                            subtitle: compactSub || extLabel,
                            blobUrl: null,
                            docIndex: idx,
                            msgDataId: msgDataId || null,
                            scrollY: scrollVal,
                            textContent: null,
                            thumbnail: ''
                        });
                    });

                    // 3) Text & link messages in chat (non-document messages)
                    var seenTextRows = [];
                    rows.forEach(function(row) {
                        var canonicalRow = row.closest('[role="row"]') || row;
                        if (seenTextRows.indexOf(canonicalRow) !== -1) return;
                        if (seenDocRows.indexOf(canonicalRow) !== -1 || isRowDocumentCard(canonicalRow)) return;
                        seenTextRows.push(canonicalRow);

                        var textEl = canonicalRow.querySelector('.copyable-text, .selectable-text');
                        if (!textEl) return;
                        var msgText = (textEl.innerText || textEl.textContent || '').trim();
                        if (!msgText || /^\d{1,2}:\d{2}(\s?[AP]M)?$/i.test(msgText)) return;

                        var dataIdNode = canonicalRow.hasAttribute('data-id') ? canonicalRow : canonicalRow.querySelector('[data-id]');
                        var msgDataId = dataIdNode ? (dataIdNode.getAttribute('data-id') || '') : '';
                        var preview = msgText.replace(/\s+/g, ' ').trim();
                        items.push({
                            id: msgDataId ? ('txt_' + msgDataId) : ('txt_' + items.length + '_' + preview.slice(0, 20)),
                            kind: 'text',
                            title: preview.slice(0, 60),
                            subtitle: 'Chat text · ' + msgText.length + ' chars',
                            blobUrl: null,
                            docIndex: null,
                            msgDataId: msgDataId || null,
                            scrollY: scrollVal,
                            textContent: msgText,
                            thumbnail: ''
                        });
                    });

                    return items;
                }

                function findChatScroller(root) {
                    var appPane = root.querySelector('[data-testid="conversation-panel-messages"], [role="application"]');
                    var el = appPane ? appPane.parentElement : root;
                    while (el && el !== document.body) {
                        if (el.scrollHeight > el.clientHeight + 20) return el;
                        el = el.parentElement;
                    }
                    var divs = root.querySelectorAll('div');
                    for (var i = 0; i < divs.length; i++) {
                        if (divs[i].scrollHeight > divs[i].clientHeight + 40) return divs[i];
                    }
                    return null;
                }

                window.__yvScanOlderChatItems = function() {
                    sweepChatHistory(3, true, false);
                };

                function sweepChatHistory(maxSteps, appendMode, restoreScroll) {
                    var root = document.querySelector('#main');
                    if (!root) {
                        window.$JS_INTERFACE_NAME.onCaptureError('Open a WhatsApp chat first to select files.');
                        return;
                    }
                    if (!appendMode) {
                        var oldDocs = document.querySelectorAll('[data-yv-doc-idx]');
                        for (var d = 0; d < oldDocs.length; d++) {
                            oldDocs[d].removeAttribute('data-yv-doc-idx');
                        }
                    }
                    var scroller = findChatScroller(root);
                    if (!scroller) {
                        var visible = scanVisibleChatItems(root, 0);
                        if (visible.length === 0 && !appendMode) {
                            window.$JS_INTERFACE_NAME.onCaptureError('No photos, documents, or text messages visible yet.');
                            return;
                        }
                        window.$JS_INTERFACE_NAME.onChatItemsScanned(JSON.stringify(visible), !!appendMode);
                        return;
                    }

                    var startScrollTop = scroller.scrollTop;
                    var merged = {};
                    function absorb(list) {
                        list.forEach(function(item) {
                            if (!merged[item.id]) merged[item.id] = item;
                        });
                    }
                    absorb(scanVisibleChatItems(root, scroller.scrollTop));

                    var steps = 0;
                    function stepScrollUp() {
                        if (steps >= maxSteps || scroller.scrollTop <= 0) {
                            var out = Object.keys(merged).map(function(k) { return merged[k]; });
                            if (restoreScroll) {
                                scroller.scrollTop = startScrollTop;
                            }
                            if (out.length === 0 && !appendMode) {
                                window.$JS_INTERFACE_NAME.onCaptureError('No photos, documents, or text messages visible yet.');
                                return;
                            }
                            window.$JS_INTERFACE_NAME.onChatItemsScanned(JSON.stringify(out), !!appendMode);
                            return;
                        }
                        steps++;
                        scroller.scrollTop = Math.max(0, scroller.scrollTop - Math.round(scroller.clientHeight * 0.78));
                        try { scroller.dispatchEvent(new Event('scroll', { bubbles: true })); } catch (e) {}
                        setTimeout(function() {
                            absorb(scanVisibleChatItems(root, scroller.scrollTop));
                            stepScrollUp();
                        }, 280);
                    }
                    stepScrollUp();
                }

                window.__yvCollectChatItems = function(append) {
                    sweepChatHistory(append ? 3 : 2, !!append, !append);
                };

                window.__yvScanActiveChatMedia = window.__yvCollectChatItems;

                function ensureViewportMeta(autoFit) {
                    var desired = autoFit
                        ? 'width=device-width, initial-scale=1.0, minimum-scale=1.0, maximum-scale=1.0, user-scalable=no'
                        : 'width=1024, initial-scale=0.5, maximum-scale=3.0, user-scalable=yes';
                    var meta = document.querySelector('meta[name="viewport"]');
                    var host = document.head || document.documentElement;
                    if (!meta && host) {
                        meta = document.createElement('meta');
                        meta.name = 'viewport';
                        host.appendChild(meta);
                    }
                    if (meta && meta.content !== desired) {
                        meta.content = desired;
                    }
                }

                function ensureResponsiveStyleTag() {
                    if (document.getElementById('__yv_responsive_css')) return;
                    var host = document.head || document.documentElement;
                    if (!host) return;
                    var style = document.createElement('style');
                    style.id = '__yv_responsive_css';
                    style.textContent = `
                        /* Pre-login QR & Phone Number Linking screen: allow scrolling & single-column mobile fit */
                        html.yv-mobile-fit[data-yv-login="1"],
                        html.yv-mobile-fit[data-yv-login="1"] body {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            height: auto !important;
                            min-height: 100% !important;
                            overflow-x: hidden !important;
                            overflow-y: auto !important;
                            margin: 0 !important;
                            padding: 0 !important;
                            -webkit-overflow-scrolling: touch !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] #app,
                        html.yv-mobile-fit[data-yv-login="1"] .app-wrapper-web,
                        html.yv-mobile-fit[data-yv-login="1"] .landing-wrapper,
                        html.yv-mobile-fit[data-yv-login="1"] .landing-window,
                        html.yv-mobile-fit[data-yv-login="1"] .landing-main {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            height: auto !important;
                            min-height: 0 !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] .landing-wrapper {
                            padding: 12px 10px 24px 10px !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] .landing-header {
                            width: 100% !important;
                            min-width: 0 !important;
                            padding: 10px 12px !important;
                            margin: 0 auto 8px auto !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] .landing-window {
                            margin: 0 auto !important;
                            border-radius: 10px !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] .landing-main {
                            flex-direction: column !important;
                            align-items: center !important;
                            padding: 16px 14px !important;
                            gap: 16px !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] .landing-main > div {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100% !important;
                            margin: 0 !important;
                            padding: 0 !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] canvas,
                        html.yv-mobile-fit[data-yv-login="1"] img {
                            max-width: 100% !important;
                            object-fit: contain !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] img {
                            height: auto !important;
                        }
                        html.yv-mobile-fit[data-yv-login="1"] input,
                        html.yv-mobile-fit[data-yv-login="1"] button {
                            max-width: 100% !important;
                            box-sizing: border-box !important;
                        }

                        /* Logged-in Mobile Workspace Shell */
                        html.yv-mobile-fit[data-yv-pane],
                        html.yv-mobile-fit[data-yv-pane] body {
                            width: 100% !important;
                            height: 100% !important;
                            min-height: 100% !important;
                            max-height: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            overflow: hidden !important;
                            margin: 0 !important;
                            padding: 0 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane] #app,
                        html.yv-mobile-fit[data-yv-pane] #app > div,
                        html.yv-mobile-fit[data-yv-pane] #app > div > div,
                        html.yv-mobile-fit[data-yv-pane] .app-wrapper-web,
                        html.yv-mobile-fit[data-yv-pane] [data-testid="app-wrapper"],
                        html.yv-mobile-fit[data-yv-pane] .two,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-shell="1"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="content"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="side"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="main"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"],
                        html.yv-mobile-fit[data-yv-pane] #pane-side,
                        html.yv-mobile-fit[data-yv-pane] #main {
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane] #app,
                        html.yv-mobile-fit[data-yv-pane] #app > div,
                        html.yv-mobile-fit[data-yv-pane] #app > div > div,
                        html.yv-mobile-fit[data-yv-pane] .app-wrapper-web,
                        html.yv-mobile-fit[data-yv-pane] .two {
                            width: 100% !important;
                            height: 100% !important;
                            min-height: 0 !important;
                            max-height: 100% !important;
                            padding: 0 !important;
                            margin: 0 !important;
                            top: 0 !important;
                            box-shadow: none !important;
                        }
                        html.yv-mobile-fit [data-yv-role="promo"] {
                            display: none !important;
                        }

                        /* List Screen (Chats, Calls, Status, Channels, Communities) */
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-shell="1"] {
                            display: flex !important;
                            flex-direction: column !important;
                            width: 100vw !important;
                            height: 100% !important;
                            min-height: 100% !important;
                            max-height: 100% !important;
                            overflow: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="content"] {
                            order: 1 !important;
                            position: relative !important;
                            flex: 1 1 0% !important;
                            width: 100vw !important;
                            height: 0 !important;
                            min-height: 0 !important;
                            max-height: 100% !important;
                            display: flex !important;
                            flex-direction: row !important;
                            overflow: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="content"][data-yv-has-nav="1"] {
                            flex-direction: column !important;
                            height: 100% !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] {
                            order: 1 !important;
                            position: relative !important;
                            left: auto !important;
                            flex: 1 1 0% !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: 100% !important;
                            min-height: 0 !important;
                            max-height: 100% !important;
                            display: flex !important;
                            flex-direction: column !important;
                            overflow-x: hidden !important;
                            overflow-y: auto !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 1 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="subactive"] {
                            position: relative !important;
                            left: auto !important;
                            right: auto !important;
                            top: auto !important;
                            bottom: auto !important;
                            transform: none !important;
                            flex: 1 1 0% !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: 100% !important;
                            min-height: 0 !important;
                            max-height: 100% !important;
                            display: flex !important;
                            flex-direction: column !important;
                            box-sizing: border-box !important;
                            overflow-x: hidden !important;
                            overflow-y: auto !important;
                            visibility: visible !important;
                            opacity: 1 !important;
                            pointer-events: auto !important;
                            z-index: 5 !important;
                        }
                        /* Constrain inner horizontal widths WITHOUT stretching vertical header/search flex heights */
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] > div:not([data-yv-role="subhidden"]):not([data-yv-role="promo"]),
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="subactive"] > div:not([data-yv-role="subhidden"]):not([data-yv-role="promo"]),
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="subactive"] > div > div:not([data-yv-role="subhidden"]),
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] header,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] #pane-side,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="grid"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="list"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="listitem"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="row"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] header,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="grid"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="list"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="listitem"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="row"] {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            box-sizing: border-box !important;
                            overflow-x: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="row"] > div,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="listitem"] > div,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="row"] > div,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="listitem"] > div {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100% !important;
                            overflow-x: hidden !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="gridcell"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="gridcell"] {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            overflow-x: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="row"] [title],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="listitem"] [title],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="row"] [title],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="listitem"] [title] {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            overflow: hidden !important;
                            text-overflow: ellipsis !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [contenteditable="true"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] [role="textbox"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] input {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            box-sizing: border-box !important;
                        }

                        /* Bottom Workspace Navigation Bar */
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] {
                            order: 2 !important;
                            position: relative !important;
                            left: auto !important;
                            flex: 0 0 52px !important;
                            width: 100vw !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            height: 52px !important;
                            min-height: 52px !important;
                            max-height: 52px !important;
                            display: flex !important;
                            flex-direction: row !important;
                            flex-wrap: nowrap !important;
                            align-items: center !important;
                            justify-content: space-evenly !important;
                            padding: 0 6px !important;
                            margin: 0 !important;
                            box-sizing: border-box !important;
                            border: none !important;
                            border-top: 1px solid rgba(128, 128, 128, 0.18) !important;
                            overflow-x: auto !important;
                            overflow-y: hidden !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 30 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] [data-yv-nav-row="1"] {
                            display: flex !important;
                            flex-direction: row !important;
                            flex-wrap: nowrap !important;
                            align-items: center !important;
                            justify-content: space-around !important;
                            flex: 0 1 auto !important;
                            height: 44px !important;
                            min-height: 0 !important;
                            max-height: 44px !important;
                            width: auto !important;
                            min-width: 0 !important;
                            max-width: none !important;
                            margin: 0 !important;
                            padding: 0 !important;
                            gap: 4px !important;
                            border: none !important;
                            overflow: visible !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] > [data-yv-nav-row="1"]:only-child {
                            flex: 1 1 auto !important;
                            width: 100% !important;
                            justify-content: space-evenly !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] hr,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] [data-yv-nav-sep="1"] {
                            display: none !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] button,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] [role="button"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] [role="tab"] {
                            position: relative !important;
                            flex: 0 0 auto !important;
                            width: 40px !important;
                            min-width: 34px !important;
                            max-width: 44px !important;
                            height: 40px !important;
                            min-height: 34px !important;
                            max-height: 44px !important;
                            margin: 0 !important;
                            padding: 2px !important;
                            display: flex !important;
                            align-items: center !important;
                            justify-content: center !important;
                            box-sizing: border-box !important;
                            pointer-events: auto !important;
                            touch-action: manipulation !important;
                        }

                        /* Active Conversation / Channel / Drawer Screen */
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-shell="1"],
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="content"] {
                            display: flex !important;
                            flex-direction: row !important;
                            width: 100vw !important;
                            height: 100% !important;
                            overflow: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="main"] {
                            position: relative !important;
                            left: auto !important;
                            flex: 1 1 100% !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: 100% !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 2 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] {
                            position: fixed !important;
                            inset: 0 !important;
                            transform: none !important;
                            display: flex !important;
                            flex-direction: column !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: 100% !important;
                            visibility: visible !important;
                            opacity: 1 !important;
                            pointer-events: auto !important;
                            z-index: 40 !important;
                            overflow-x: hidden !important;
                            overflow-y: auto !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-yv-main-header="1"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="application"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-testid="conversation-panel-messages"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] > div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-id] {
                            max-width: 100% !important;
                            min-width: 0 !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-yv-main-header="1"] {
                            padding-left: 48px !important;
                            padding-right: 4px !important;
                            min-height: 52px !important;
                            gap: 4px !important;
                        }
                        #__yv_native_back_btn {
                            position: fixed;
                            left: 2px;
                            top: 8px;
                            width: 44px;
                            height: 44px;
                            border: none;
                            border-radius: 50%;
                            background: transparent;
                            display: none;
                            align-items: center;
                            justify-content: center;
                            padding: 0;
                            margin: 0;
                            z-index: 39;
                            cursor: pointer;
                            user-select: none;
                            touch-action: manipulation;
                            -webkit-tap-highlight-color: transparent;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header > div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > header > div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-yv-main-header="1"] > div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer > div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer > div {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header [role="button"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header button,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > header [role="button"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > header button,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-yv-main-header="1"] [role="button"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-yv-main-header="1"] button {
                            flex-shrink: 0 !important;
                            margin-left: 0 !important;
                            margin-right: 0 !important;
                            padding: 5px !important;
                            min-width: 32px !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer [role="button"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer button,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer [role="button"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer button,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] footer [role="button"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] footer button {
                            flex-shrink: 0 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer [contenteditable="true"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer [role="textbox"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer [contenteditable="true"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer [role="textbox"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [contenteditable="true"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="textbox"] {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            white-space: pre-wrap !important;
                            overflow-wrap: anywhere !important;
                            word-break: break-word !important;
                        }
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] > div,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] > div > div,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] section,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] footer,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] header,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="row"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="listitem"],
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] [role="gridcell"],
                        html.yv-mobile-fit [role="dialog"],
                        html.yv-mobile-fit [role="dialog"] > div,
                        html.yv-mobile-fit [role="dialog"] > div > div,
                        html.yv-mobile-fit [data-animate-modal-popup="true"],
                        html.yv-mobile-fit [data-animate-modal-popup="true"] > div,
                        html.yv-mobile-fit [data-animate-modal-popup="true"] > div > div {
                            max-width: 100vw !important;
                            min-width: 0 !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] input,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] textarea,
                        html.yv-mobile-fit [role="dialog"] input,
                        html.yv-mobile-fit [data-animate-modal-popup="true"] input {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] img,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] video,
                        html.yv-mobile-fit[data-yv-pane] [data-yv-role="drawer"] canvas,
                        html.yv-mobile-fit [role="dialog"] img,
                        html.yv-mobile-fit [role="dialog"] video,
                        html.yv-mobile-fit [data-animate-modal-popup="true"] img,
                        html.yv-mobile-fit [data-animate-modal-popup="true"] video {
                            max-width: 100% !important;
                            max-height: 80vh !important;
                            object-fit: contain !important;
                        }
                        html.yv-mobile-fit button,
                        html.yv-mobile-fit [role="button"] {
                            -webkit-touch-callout: none !important;
                            touch-action: manipulation !important;
                        }
                        html.yv-mobile-fit [data-animate-dropdown="true"],
                        html.yv-mobile-fit [role="menu"],
                        html.yv-mobile-fit [role="listbox"] {
                            max-width: calc(100vw - 16px) !important;
                            max-height: 75vh !important;
                            overflow-y: auto !important;
                            box-sizing: border-box !important;
                            z-index: 90 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .message-in,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .message-out,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-id]:not([data-testid="msg-container"]),
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-yv-msg-wrap="1"] {
                            width: 100% !important;
                            max-width: 100% !important;
                            min-width: 0 !important;
                            padding-left: 8px !important;
                            padding-right: 8px !important;
                            padding-inline-start: 8px !important;
                            padding-inline-end: 8px !important;
                            margin-left: 0 !important;
                            margin-right: 0 !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] {
                            padding-left: 0 !important;
                            padding-right: 0 !important;
                            padding-inline-start: 0 !important;
                            padding-inline-end: 0 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-testid="msg-container"] {
                            max-width: 82vw !important;
                            min-width: 0 !important;
                            width: auto !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] section,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] p,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] a,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] pre,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] code,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] span {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] img,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] video,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] canvas {
                            max-width: 100% !important;
                            height: auto !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="application"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] {
                            width: 100% !important;
                            overflow-x: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > div > footer {
                            padding: 4px 6px 6px 6px !important;
                            min-height: 0 !important;
                            overflow: visible !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] [title],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] span,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] a,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] p {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            white-space: normal !important;
                            overflow-wrap: anywhere !important;
                            word-break: break-word !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .copyable-text,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .selectable-text,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .copyable-text span,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .selectable-text span,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] pre,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] code {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            white-space: pre-wrap !important;
                            overflow-wrap: anywhere !important;
                            word-break: break-word !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] [data-icon],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] svg {
                            flex-shrink: 0 !important;
                        }

                        /* Keep inactive panes offscreen without breaking React/Virtualizer layout */
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="side"],
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="nav"],
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="splash"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="main"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="splash"],
                        html.yv-mobile-fit [data-yv-role="subhidden"] {
                            position: fixed !important;
                            left: -200vw !important;
                            top: 0 !important;
                            width: 100vw !important;
                            height: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            visibility: hidden !important;
                            opacity: 0 !important;
                            pointer-events: none !important;
                            z-index: -1 !important;
                        }
                        html.yv-mobile-fit [data-yv-role="splash"] *,
                        html.yv-mobile-fit [data-yv-role="subhidden"] * {
                            visibility: hidden !important;
                            pointer-events: none !important;
                        }
                    `;
                    host.appendChild(style);
                }

                function setRoleAttr(el, roleName) {
                    if (!el) return;
                    if (el.getAttribute('data-yv-role') !== roleName) {
                        el.setAttribute('data-yv-role', roleName);
                    }
                }

                function findDirectChildContaining(parent, target) {
                    if (!parent || !target) return null;
                    var children = parent.children;
                    for (var i = 0; i < children.length; i++) {
                        if (children[i] === target || children[i].contains(target)) {
                            return children[i];
                        }
                    }
                    return null;
                }

                function findLowestCommonAncestor(a, b) {
                    if (!a || !b) return null;
                    var ancestors = [];
                    var curr = a.parentElement;
                    while (curr) {
                        ancestors.push(curr);
                        curr = curr.parentElement;
                    }
                    curr = b.parentElement;
                    while (curr) {
                        if (ancestors.indexOf(curr) !== -1) return curr;
                        curr = curr.parentElement;
                    }
                    return null;
                }

                function findWorkspaceNavRail(paneSide) {
                    var bestEl = null;
                    var bestScore = 0;
                    var paneRect = paneSide ? paneSide.getBoundingClientRect() : null;
                    var candidates = document.querySelectorAll('[data-yv-nav-root="1"], #app header, #app nav, #app [role="navigation"], #app [role="tablist"], header, nav');
                    for (var i = 0; i < candidates.length; i++) {
                        var el = candidates[i];
                        if (el.closest && (el.closest('#main') || el.closest('#pane-side'))) continue;
                        var btns = el.querySelectorAll('button, [role="button"], [role="tab"]');
                        if (btns.length < 3) continue;
                        var alreadyNav = el.getAttribute('data-yv-role') === 'nav' || el.getAttribute('data-yv-nav-root') === '1';
                        var kwHits = 0;
                        for (var b = 0; b < btns.length; b++) {
                            var lbl = getNavButtonLabel(btns[b]);
                            if (/chat|call|status|update|channel|communit|meta|setting|profile/i.test(lbl)) {
                                kwHits++;
                            }
                        }
                        if (kwHits < 2 && !alreadyNav) continue;
                        // Avoid mistaking the horizontal Chats-pane top bar (<header> sitting directly above #pane-side) for the workspace nav rail.
                        // Never reject an element already tagged as the workspace nav bar (since our mobile CSS flattens it into a horizontal bottom bar!).
                        var er = el.getBoundingClientRect();
                        if (!alreadyNav && paneSide && el.parentElement && el.parentElement.contains(paneSide) && er.width > 140 && er.height > 20 && er.height < 110) {
                            var sitsAbovePaneSide = !paneRect || paneRect.height < 40 || er.bottom <= paneRect.top + 24;
                            if (sitsAbovePaneSide) {
                                continue;
                            }
                        }
                        var isVerticalRail = er.height > 240 && er.width > 0 && er.width < 110;
                        var score = (el.tagName === 'HEADER' || el.tagName === 'NAV' ? 100 : 50) + kwHits * 30 + btns.length + (isVerticalRail ? 120 : 0) + (alreadyNav ? 250 : 0);
                        if (score > bestScore) {
                            bestScore = score;
                            bestEl = el;
                        }
                    }
                    if (bestEl && bestEl.getAttribute('data-yv-nav-root') !== '1') {
                        bestEl.setAttribute('data-yv-nav-root', '1');
                    }
                    return bestEl;
                }

                function hasHorizontalSiblingColumn(el) {
                    var parent = el && el.parentElement;
                    if (!parent || parent === document.body || parent === document.documentElement) return false;
                    if (parent.children.length < 2) return false;
                    var st = window.getComputedStyle(parent);
                    var isHorizFlex = (st.display === 'flex' || st.display === 'inline-flex') &&
                        (st.flexDirection === 'row' || st.flexDirection === 'row-reverse');
                    var isGrid = st.display === 'grid' || st.display === 'inline-grid';
                    if (!isHorizFlex && !isGrid && !parent.classList.contains('two')) return false;
                    var er = el.getBoundingClientRect();
                    for (var i = 0; i < parent.children.length; i++) {
                        var sib = parent.children[i];
                        if (sib === el || isPortalOrEmptyMount(sib) || isElementHiddenByWhatsApp(sib)) continue;
                        var sr = sib.getBoundingClientRect();
                        if (sr.width > 120 && sr.height >= Math.max(200, window.innerHeight * 0.35) && (sr.left >= er.right - 24 || er.left >= sr.right - 24)) {
                            return true;
                        }
                    }
                    return false;
                }

                function findWorkspaceShellFromNav(navEl, paneSide, mainPane) {
                    if (!navEl) return null;
                    var curr = navEl;
                    var best = null;
                    while (curr && curr.parentElement && curr.parentElement !== document.body && curr.parentElement !== document.documentElement) {
                        if (curr === paneSide || (paneSide && curr.contains(paneSide)) || (mainPane && curr.contains(mainPane))) {
                            break;
                        }
                        var parent = curr.parentElement;
                        if (parent.children.length >= 2) {
                            var hasContentSibling = false;
                            for (var i = 0; i < parent.children.length; i++) {
                                var sib = parent.children[i];
                                if (sib === curr || isPortalOrEmptyMount(sib)) continue;
                                var r = sib.getBoundingClientRect();
                                var hasContent = !!(sib.querySelector && sib.querySelector('#pane-side, #main, input, [role="row"], [role="listitem"], [role="textbox"], header'));
                                if ((r.height >= Math.max(200, window.innerHeight * 0.35) && r.width > 40) || hasContent) {
                                    hasContentSibling = true;
                                    break;
                                }
                            }
                            if (hasContentSibling) {
                                var st = window.getComputedStyle(parent);
                                var isHorizOrGrid = ((st.display === 'flex' || st.display === 'inline-flex') &&
                                    (st.flexDirection === 'row' || st.flexDirection === 'row-reverse')) ||
                                    st.display === 'grid' || st.display === 'inline-grid';
                                var containsRequired = (!paneSide || parent.contains(paneSide)) && (!mainPane || parent.contains(mainPane));
                                var wrapsContentHost = false;
                                if (isHorizOrGrid || parent.classList.contains('two')) {
                                    best = { shell: parent, navCol: curr };
                                    if (containsRequired && !hasHorizontalSiblingColumn(parent)) {
                                        return best;
                                    }
                                } else if (!best && (st.display === 'flex' || st.display === 'inline-flex') && containsRequired && !hasHorizontalSiblingColumn(parent)) {
                                    for (var k = 0; k < parent.children.length; k++) {
                                        var ck = parent.children[k];
                                        if (ck !== curr && ck.children && ck.children.length >= 2) {
                                            wrapsContentHost = true;
                                            break;
                                        }
                                    }
                                    if (wrapsContentHost) {
                                        best = { shell: parent, navCol: curr };
                                    }
                                }
                            }
                        }
                        curr = parent;
                    }
                    return best;
                }

                function findHorizontalShellFromSide(paneSide, navEl) {
                    var curr = paneSide;
                    var best = null;
                    while (curr && curr.parentElement && curr.parentElement !== document.body && curr.parentElement !== document.documentElement) {
                        var parent = curr.parentElement;
                        if (navEl && !parent.contains(navEl)) {
                            curr = parent;
                            continue;
                        }
                        if (parent.children.length >= 2) {
                            var style = window.getComputedStyle(parent);
                            var isHorizFlex = (style.display === 'flex' || style.display === 'inline-flex') &&
                                (style.flexDirection === 'row' || style.flexDirection === 'row-reverse');
                            var isGrid = style.display === 'grid' || style.display === 'inline-grid';
                            if (isHorizFlex || isGrid || parent.classList.contains('two')) {
                                var cr = curr.getBoundingClientRect();
                                var hasRightSibling = false;
                                for (var i = 0; i < parent.children.length; i++) {
                                    var sib = parent.children[i];
                                    if (sib === curr || isPortalOrEmptyMount(sib) || isElementHiddenByWhatsApp(sib)) continue;
                                    var sr = sib.getBoundingClientRect();
                                    if (sr.width > 120 && sr.height >= Math.max(200, window.innerHeight * 0.35) && sr.left >= cr.right - 24) {
                                        hasRightSibling = true;
                                        break;
                                    }
                                }
                                best = { shell: parent, sideCol: curr };
                                if (hasRightSibling || parent.classList.contains('two')) {
                                    return best;
                                }
                            }
                        }
                        curr = parent;
                    }
                    return best;
                }

                function tagWindowsDownloadPromo(sideCol, paneSide) {
                    if (!sideCol) return;
                    var candidates = sideCol.querySelectorAll('div, section, aside');
                    for (var i = 0; i < candidates.length; i++) {
                        var el = candidates[i];
                        if (el === paneSide || el.contains(paneSide) || (paneSide && paneSide.contains(el))) continue;
                        var text = (el.textContent || '').trim();
                        if (text.length > 0 && text.length < 180 &&
                            /Get WhatsApp for (Windows|Mac)|Download WhatsApp/i.test(text)) {
                            var rect = el.getBoundingClientRect();
                            if (rect.height > 20 && rect.height < 260) {
                                setRoleAttr(el, 'promo');
                                break;
                            }
                        }
                    }
                }

                function clearDynamicRoles() {
                    var oldShells = document.querySelectorAll('[data-yv-shell]');
                    for (var i = 0; i < oldShells.length; i++) {
                        oldShells[i].removeAttribute('data-yv-shell');
                    }
                    var oldRoles = document.querySelectorAll('[data-yv-role]');
                    for (var j = 0; j < oldRoles.length; j++) {
                        oldRoles[j].removeAttribute('data-yv-role');
                    }
                    var oldNavRows = document.querySelectorAll('[data-yv-nav-row]');
                    for (var nr = 0; nr < oldNavRows.length; nr++) {
                        oldNavRows[nr].removeAttribute('data-yv-nav-row');
                    }
                    var oldNavSeps = document.querySelectorAll('[data-yv-nav-sep]');
                    for (var ns = 0; ns < oldNavSeps.length; ns++) {
                        oldNavSeps[ns].removeAttribute('data-yv-nav-sep');
                    }
                    var oldMainHeaders = document.querySelectorAll('[data-yv-main-header]');
                    for (var mh = 0; mh < oldMainHeaders.length; mh++) {
                        oldMainHeaders[mh].removeAttribute('data-yv-main-header');
                    }
                }

                function clearSubRolesInside(container, keepMap) {
                    if (!container) return;
                    var subs = container.querySelectorAll('[data-yv-role="subactive"], [data-yv-role="subhidden"]');
                    for (var i = 0; i < subs.length; i++) {
                        var el = subs[i];
                        if (keepMap && keepMap.indexOf(el) !== -1) continue;
                        el.removeAttribute('data-yv-role');
                    }
                }

                function isElementHiddenByWhatsApp(el) {
                    if (!el) return true;
                    if (el.hasAttribute('hidden') || el.getAttribute('aria-hidden') === 'true') return true;
                    var st = window.getComputedStyle(el);
                    if (st.display === 'none') return true;
                    var role = el.getAttribute('data-yv-role');
                    if (role !== 'subhidden' && role !== 'splash' && role !== 'side' && role !== 'main') {
                        if (st.visibility === 'hidden' || st.opacity === '0') return true;
                    }
                    return false;
                }

                function isElementVisibleInViewport(el) {
                    if (!el || isElementHiddenByWhatsApp(el)) return false;
                    var r = el.getBoundingClientRect();
                    if (r.width < 8 || r.height < 8) return false;
                    var vw = window.innerWidth || document.documentElement.clientWidth || 0;
                    var vh = window.innerHeight || document.documentElement.clientHeight || 0;
                    if (vw > 0 && (r.right <= 2 || r.left >= vw - 2)) return false;
                    if (vh > 0 && (r.bottom <= 2 || r.top >= vh - 2)) return false;
                    return true;
                }

                function isPortalOrEmptyMount(el) {
                    if (!el) return true;
                    if (el.tagName === 'SPAN') return true;
                    if (!el.firstElementChild && !(el.textContent || '').trim()) return true;
                    var rect = el.getBoundingClientRect();
                    if (rect.height < 120 && rect.width < 120) return true;
                    return false;
                }

                function hasRealDrawerControls(el) {
                    if (!el || !el.querySelector) return false;
                    if (isIdleDesktopSplash(el)) return false;
                    return !!el.querySelector(
                        '#main footer, #main [contenteditable="true"], #main [role="textbox"], ' +
                        '#main [data-testid="conversation-panel-messages"], #main [role="application"], ' +
                        '#pane-side, header, footer, textarea, [contenteditable="true"], [role="textbox"], ' +
                        'input:not([type="file"]):not([type="hidden"]), ' +
                        '[role="row"], [role="listitem"], [role="grid"], [role="list"], [role="progressbar"], ' +
                        '[data-icon*="back" i], button [data-icon="x"], [role="button"] [data-icon="x"], ' +
                        'button [data-icon="x-alt"], [role="button"] [data-icon="x-alt"], ' +
                        'button [data-icon="close"], [role="button"] [data-icon="close"], ' +
                        '[aria-label*="Back" i], button[aria-label*="Close" i], [role="button"][aria-label*="Close" i], ' +
                        '[data-testid*="back" i], button[data-testid*="close" i], [role="button"][data-testid*="close" i]'
                    );
                }

                function isActiveDrawerCandidate(el, paneSide) {
                    if (!el || isPortalOrEmptyMount(el) || isElementHiddenByWhatsApp(el) || isIdleDesktopSplash(el)) return false;
                    if (paneSide && (el === paneSide || el.contains(paneSide))) return false;
                    return hasRealDrawerControls(el);
                }

                function ensureOpaqueDrawerSurface(drawerEl) {
                    try {
                        if (!drawerEl) return;
                        var st = window.getComputedStyle(drawerEl);
                        var bg = st.backgroundColor || '';
                        if (!bg || bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)') {
                            var sample = document.querySelector('#pane-side, #main, #app > div, body');
                            var sampleBg = sample ? window.getComputedStyle(sample).backgroundColor : '';
                            if (!sampleBg || sampleBg === 'transparent' || sampleBg === 'rgba(0, 0, 0, 0)') {
                                sampleBg = '#ffffff';
                            }
                            if (drawerEl.style.backgroundColor !== sampleBg) {
                                drawerEl.style.backgroundColor = sampleBg;
                            }
                        }
                    } catch (e) {}
                }

                function hasVisibleOverlayModal() {
                    var modals = document.querySelectorAll('[data-testid*="media-viewer" i], [data-animate-modal-popup="true"], [role="dialog"]');
                    for (var i = 0; i < modals.length; i++) {
                        var m = modals[i];
                        if (m.getAttribute('data-yv-role') === 'splash') continue;
                        if (isElementHiddenByWhatsApp(m) || isIdleDesktopSplash(m)) continue;
                        var r = m.getBoundingClientRect();
                        if (r.height > 80 && r.width > 100 && (m.querySelector('button, [role="button"], input, [contenteditable="true"], img, video') || (m.innerText || '').trim().length > 0)) {
                            return m;
                        }
                    }
                    return null;
                }

                function isIdleDesktopSplash(el) {
                    if (!el) return true;
                    if (el.querySelector && el.querySelector('#pane-side, [role="textbox"], [contenteditable="true"], textarea, input:not([type="file"]):not([type="hidden"]), [data-testid="conversation-panel-messages"]')) {
                        return false;
                    }
                    if (el.querySelector && el.querySelector('header [data-icon*="back" i], header [aria-label*="Back" i], header [title*="Back" i], [data-icon*="back" i], [data-testid*="back" i]')) {
                        return false;
                    }
                    if (el.querySelector && el.querySelector('button[aria-label*="Close" i], [role="button"][aria-label*="Close" i], button [data-icon="x"], [role="button"] [data-icon="x"], button [data-icon="x-alt"], [role="button"] [data-icon="x-alt"], button [data-icon="close"], [role="button"] [data-icon="close"]')) {
                        return false;
                    }
                    var hasHeader = !!(el.querySelector && el.querySelector('header'));
                    var hasListOrChatDom = !!(el.querySelector && el.querySelector('footer, [role="application"], [role="row"], [role="listitem"], [role="grid"], [role="list"], [role="progressbar"]'));
                    var txt = (el.innerText || el.textContent || '').trim();
                    var hasStrongIdleSplashText = /Download WhatsApp|WhatsApp for (Windows|Mac)|Get WhatsApp|download the (Windows|Mac) app|faster experience when you download|Get extra features like voice and video calling|screen sharing and more|Send and receive messages without keeping your phone online|Use WhatsApp on up to \d+ linked devices|Click on a contact to view|Personal messages are end-to-end encrypted|Select a chat|Welcome to WhatsApp/i.test(txt);
                    var hasTabEmptyPlaceholderText = !hasHeader && !hasListOrChatDom && /Your personal calls are end-to-end encrypted|Make calls from WhatsApp Web|Stay updated on topics|Discover channels|Share status updates|Create a community|Stay connected with a community/i.test(txt);
                    var hasQuickActionHome = (/Send document/i.test(txt) && (/Add contact|Invite a friend|Ask Meta AI/i.test(txt))) ||
                        (/Add contact/i.test(txt) && /Invite a friend/i.test(txt));
                    if (!hasListOrChatDom && !hasHeader && (hasStrongIdleSplashText || hasTabEmptyPlaceholderText || hasQuickActionHome) && txt.length < 1800) {
                        return true;
                    }
                    if ((hasStrongIdleSplashText || hasQuickActionHome) && !hasListOrChatDom && txt.length < 1800) {
                        return true;
                    }
                    if (hasHeader || hasListOrChatDom) {
                        return false;
                    }
                    return true;
                }

                function isConversationDetailPanel(el, paneSide) {
                    if (!el || isIdleDesktopSplash(el)) return false;
                    if (el.querySelector && el.querySelector('#main')) return true;
                    if (paneSide && el.contains(paneSide)) return false;
                    // Only treat as detail panel if it has a composer/feed/follow action (not left list search)
                    var hasComposerOrFeed = !!(el.querySelector && el.querySelector('footer, [role="textbox"][contenteditable="true"], [data-testid="conversation-panel-messages"], button[aria-label*="Follow" i]'));
                    return hasComposerOrFeed;
                }

                function getNavButtonLabel(btn) {
                    if (!btn) return '';
                    var parts = [
                        btn.getAttribute('aria-label') || '',
                        btn.getAttribute('title') || '',
                        btn.getAttribute('data-testid') || '',
                        btn.getAttribute('data-tab') || ''
                    ];
                    if (btn.querySelectorAll) {
                        var icons = btn.querySelectorAll('[data-icon], [aria-label], [title]');
                        for (var i = 0; i < icons.length; i++) {
                            parts.push(icons[i].getAttribute('data-icon') || '');
                            parts.push(icons[i].getAttribute('aria-label') || '');
                            parts.push(icons[i].getAttribute('title') || '');
                        }
                        if (parts.join('').trim() === '' && btn.querySelector('img')) {
                            parts.push('profile');
                        }
                    }
                    return parts.join(' ').toLowerCase();
                }

                function classifyTabLabel(lbl) {
                    if (!lbl) return '';
                    if (/call/i.test(lbl)) return 'calls';
                    if (/status|update/i.test(lbl)) return 'status';
                    if (/channel|newsletter/i.test(lbl)) return 'channels';
                    if (/communit/i.test(lbl)) return 'communities';
                    if (/meta/i.test(lbl)) return 'meta';
                    if (/chat/i.test(lbl)) return 'chats';
                    if (/setting/i.test(lbl)) return 'settings';
                    if (/profile|account/i.test(lbl)) return 'profile';
                    if (/media|gallery|archived|starred/i.test(lbl)) return 'media';
                    return '';
                }

                function detectSelectedNavTab(navCol) {
                    if (navCol && navCol.querySelectorAll) {
                        var activeBtns = navCol.querySelectorAll('[aria-selected="true"], [aria-pressed="true"], [aria-current="page"], [aria-current="true"], [data-active="true"]');
                        for (var i = 0; i < activeBtns.length; i++) {
                            var tab = classifyTabLabel(getNavButtonLabel(activeBtns[i]));
                            if (tab) return tab;
                        }
                        var filledIcons = navCol.querySelectorAll('[data-icon$="-filled"]');
                        for (var f = 0; f < filledIcons.length; f++) {
                            var btnHost = filledIcons[f].closest('button, [role="button"], [role="tab"]');
                            var fTab = classifyTabLabel(getNavButtonLabel(btnHost || filledIcons[f]));
                            if (fTab) return fTab;
                        }
                    }
                    return window.__yvActiveTabHint || 'chats';
                }

                function isFullHeightPanel(ch, minHeight) {
                    if (!ch || isPortalOrEmptyMount(ch) || isElementHiddenByWhatsApp(ch)) return false;
                    var kr = ch.getBoundingClientRect();
                    return kr.height >= minHeight && kr.width > 40;
                }

                function resolveNestedSplitInsideSide(sideCol, activeTab, paneSide) {
                    if (!sideCol || !sideCol.children) {
                        clearSubRolesInside(sideCol, []);
                        return false;
                    }
                    var minPanelH = Math.max(180, Math.round(window.innerHeight * 0.35));
                    var activeEl = document.activeElement;
                    var containers = [];
                    var seen = [];
                    function pushUniqueContainer(node) {
                        if (!node || !node.children || node === paneSide) return;
                        if (seen.indexOf(node) !== -1) return;
                        seen.push(node);
                        containers.push(node);
                    }
                    if (paneSide && sideCol.contains(paneSide)) {
                        var anc = paneSide.parentElement;
                        while (anc && sideCol.contains(anc)) {
                            pushUniqueContainer(anc);
                            if (anc === sideCol) break;
                            anc = anc.parentElement;
                        }
                    }
                    var queue = [{ node: sideCol, depth: 0 }];
                    while (queue.length > 0 && seen.length < 60) {
                        var item = queue.shift();
                        pushUniqueContainer(item.node);
                        if (item.depth < 4 && item.node.children) {
                            for (var q = 0; q < item.node.children.length; q++) {
                                var qChild = item.node.children[q];
                                if (qChild && qChild !== paneSide && !qChild.closest('#pane-side')) {
                                    queue.push({ node: qChild, depth: item.depth + 1 });
                                }
                            }
                        }
                    }
                    for (var ci = 0; ci < containers.length; ci++) {
                        var box = containers[ci];
                        if (!box || !box.children || box.children.length < 2) continue;
                        var tallKids = [];
                        for (var k = 0; k < box.children.length; k++) {
                            var ch = box.children[k];
                            if (ch.getAttribute('data-yv-role') === 'promo') continue;
                            if (isIdleDesktopSplash(ch)) {
                                setRoleAttr(ch, 'splash');
                                continue;
                            }
                            if (isFullHeightPanel(ch, minPanelH)) {
                                tallKids.push(ch);
                            }
                        }
                        if (tallKids.length < 2) continue;

                        var chosen = null;
                        // 1) Never hide the panel currently holding keyboard focus!
                        if (activeEl && activeEl !== document.body) {
                            for (var f = 0; f < tallKids.length; f++) {
                                if (tallKids[f] === activeEl || tallKids[f].contains(activeEl)) {
                                    chosen = tallKids[f];
                                    break;
                                }
                            }
                        }
                        // 2) If a newly opened drawer/view (Archived, New Chat, Own Profile, Settings, Starred, Status, Channels) sits beside #pane-side, show it!
                        if (!chosen) {
                            for (var b = tallKids.length - 1; b >= 0; b--) {
                                var cand = tallKids[b];
                                var isPaneHost = paneSide && (cand === paneSide || cand.contains(paneSide));
                                if (!isPaneHost && !isIdleDesktopSplash(cand)) {
                                    chosen = cand;
                                    break;
                                }
                            }
                        }
                        // 3) Otherwise show #pane-side if present
                        if (!chosen && paneSide) {
                            for (var a = 0; a < tallKids.length; a++) {
                                if (tallKids[a] === paneSide || tallKids[a].contains(paneSide)) {
                                    chosen = tallKids[a];
                                    break;
                                }
                            }
                        }
                        if (!chosen) chosen = tallKids[tallKids.length - 1];

                        clearSubRolesInside(sideCol, tallKids);
                        for (var m = 0; m < tallKids.length; m++) {
                            setRoleAttr(tallKids[m], tallKids[m] === chosen ? 'subactive' : 'subhidden');
                        }
                        var isNonPaneSubActive = !paneSide || (chosen !== paneSide && !chosen.contains(paneSide));
                        return isNonPaneSubActive;
                    }
                    clearSubRolesInside(sideCol, []);
                    return false;
                }

                function detectNestedRightDrawers(mainCol, mainPane, discoveredDrawers) {
                    if (!mainCol || !mainPane) return;
                    var minPanelH = Math.max(200, Math.round(window.innerHeight * 0.4));
                    var curr = mainPane;
                    while (curr && curr !== mainCol) {
                        var parent = curr.parentElement;
                        if (!parent) break;
                        for (var i = 0; i < parent.children.length; i++) {
                            var sib = parent.children[i];
                            if (sib === curr || sib.contains(mainPane)) continue;
                            if (isFullHeightPanel(sib, minPanelH) && isActiveDrawerCandidate(sib, null) && isElementVisibleInViewport(sib)) {
                                discoveredDrawers.push(sib);
                            }
                        }
                        curr = parent;
                    }
                }

                function fitMainMessageRows(mainPane) {
                    try {
                        if (!mainPane || !mainPane.querySelectorAll) return;
                        var rows = mainPane.querySelectorAll('[role="row"]');
                        for (var r = 0; r < rows.length; r++) {
                            var row = rows[r];
                            var divs = row.querySelectorAll('div');
                            for (var d = 0; d < divs.length; d++) {
                                var div = divs[d];
                                if (div.getAttribute('data-yv-msg-wrap') === '1') continue;
                                if (div.getAttribute('data-testid') === 'msg-container') continue;
                                if (div.closest && div.closest('[data-testid="msg-container"]')) continue;
                                if (div.querySelector && div.querySelector('.message-in, .message-out, [data-testid="msg-container"]')) {
                                    var cs = window.getComputedStyle(div);
                                    var pl = parseFloat(cs.paddingLeft) || 0;
                                    var pr = parseFloat(cs.paddingRight) || 0;
                                    if (pl > 18 || pr > 18) {
                                        div.setAttribute('data-yv-msg-wrap', '1');
                                    }
                                }
                            }
                        }
                    } catch (e) {}
                }

                function syncNativeBackButton(visible, mainPane) {
                    try {
                        if (!document.body) return;
                        var btn = document.getElementById('__yv_native_back_btn');
                        if (!visible) {
                            if (btn && btn.style.display !== 'none') btn.style.display = 'none';
                            return;
                        }
                        var header = mainPane && mainPane.querySelector ? mainPane.querySelector('header') : null;
                        if (!header) {
                            if (btn && btn.style.display !== 'none') btn.style.display = 'none';
                            return;
                        }
                        if (header.getAttribute('data-yv-main-header') !== '1') {
                            var staleHeaders = document.querySelectorAll('[data-yv-main-header="1"]');
                            for (var sh = 0; sh < staleHeaders.length; sh++) {
                                if (staleHeaders[sh] !== header) staleHeaders[sh].removeAttribute('data-yv-main-header');
                            }
                            header.setAttribute('data-yv-main-header', '1');
                        }
                        var hr = header.getBoundingClientRect();
                        if (hr.height < 24 || hr.width < 120) {
                            if (btn && btn.style.display !== 'none') btn.style.display = 'none';
                            return;
                        }
                        if (!btn) {
                            btn = document.createElement('button');
                            btn.id = '__yv_native_back_btn';
                            btn.type = 'button';
                            btn.setAttribute('aria-label', 'Back');
                            btn.innerHTML = '<svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor" aria-hidden="true"><path d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"/></svg>';
                            btn.addEventListener('click', function(ev) {
                                ev.preventDefault();
                                ev.stopPropagation();
                                window.__yvShowChatList && window.__yvShowChatList();
                            });
                            document.body.appendChild(btn);
                        }
                        var iconSample = header.querySelector('button svg, [role="button"] svg, [data-icon], button');
                        var iconColor = iconSample ? window.getComputedStyle(iconSample).color : '';
                        if (!iconColor || iconColor === 'rgba(0, 0, 0, 0)' || iconColor === 'transparent' || iconColor === 'rgb(255, 255, 255)') {
                            var headerBg = window.getComputedStyle(header).backgroundColor || '';
                            var rgbMatch = headerBg.match(/\d+/g);
                            var isDarkHeader = rgbMatch && rgbMatch.length >= 3 &&
                                ((+rgbMatch[0] * 0.299 + +rgbMatch[1] * 0.587 + +rgbMatch[2] * 0.114) < 128);
                            iconColor = isDarkHeader ? '#aebac1' : '#54656f';
                        }
                        var targetTop = Math.max(2, Math.round(hr.top + (hr.height - 44) / 2)) + 'px';
                        if (btn.style.color !== iconColor) btn.style.color = iconColor;
                        if (btn.style.top !== targetTop) btn.style.top = targetTop;
                        if (btn.style.display !== 'inline-flex') btn.style.display = 'inline-flex';
                    } catch (e) {}
                }

                function clampFloatingMenus() {
                    try {
                        var menus = document.querySelectorAll('[data-animate-dropdown="true"], [role="menu"], [role="listbox"]');
                        var vw = window.innerWidth || document.documentElement.clientWidth || 0;
                        var vh = window.innerHeight || document.documentElement.clientHeight || 0;
                        if (!vw) return;
                        for (var i = 0; i < menus.length; i++) {
                            var menu = menus[i];
                            if (isElementHiddenByWhatsApp(menu)) continue;
                            var rect = menu.getBoundingClientRect();
                            if (rect.width < 20 || rect.height < 20) continue;
                            // Adjust via marginLeft/marginTop so Popper/Floating-UI translate3d coordinates remain valid
                            var st = window.getComputedStyle(menu);
                            var currMl = parseFloat(st.marginLeft) || 0;
                            if (rect.right > vw - 6) {
                                var shiftRight = Math.ceil(rect.right - (vw - 6));
                                if (shiftRight >= 2) {
                                    var nextMlR = Math.round(currMl - shiftRight) + 'px';
                                    if (menu.style.marginLeft !== nextMlR) menu.style.marginLeft = nextMlR;
                                }
                            } else if (rect.left < 6) {
                                var shiftLeft = Math.ceil(6 - rect.left);
                                if (shiftLeft >= 2) {
                                    var nextMlL = Math.round(currMl + shiftLeft) + 'px';
                                    if (menu.style.marginLeft !== nextMlL) menu.style.marginLeft = nextMlL;
                                }
                            }
                            rect = menu.getBoundingClientRect();
                            var currMt = parseFloat(st.marginTop) || 0;
                            if (rect.bottom > vh - 6) {
                                var shiftBottom = Math.ceil(rect.bottom - (vh - 6));
                                if (shiftBottom >= 2) {
                                    var nextMtB = Math.round(currMt - shiftBottom) + 'px';
                                    if (menu.style.marginTop !== nextMtB) menu.style.marginTop = nextMtB;
                                }
                            } else if (rect.top < 6) {
                                var shiftTop = Math.ceil(6 - rect.top);
                                if (shiftTop >= 2) {
                                    var nextMtT = Math.round(currMt + shiftTop) + 'px';
                                    if (menu.style.marginTop !== nextMtT) menu.style.marginTop = nextMtT;
                                }
                            }
                        }
                    } catch (e) {}
                }

                function updateResponsiveLayout() {
                    window.__yvInLayoutUpdate = true;
                    try {
                        window.__yvEnsureBridgeObservers && window.__yvEnsureBridgeObservers();
                        ensureViewportMeta(window.__yvAutoFit);
                        ensureResponsiveStyleTag();
                        var rootHtml = document.documentElement;
                        var isNarrow = !!window.__yvAutoFit && window.innerWidth < 740;

                        if (!isNarrow) {
                            syncNativeBackButton(false, null);
                            if (window.__yvAutoFit && !window.__yvReflowRetry) {
                                window.__yvReflowRetry = true;
                                setTimeout(function() {
                                    window.__yvReflowRetry = false;
                                    updateResponsiveLayout();
                                }, 90);
                            }
                            if (rootHtml.classList.contains('yv-mobile-fit')) {
                                rootHtml.classList.remove('yv-mobile-fit');
                            }
                            rootHtml.removeAttribute('data-yv-pane');
                            rootHtml.removeAttribute('data-yv-login');
                            if (window.$JS_INTERFACE_NAME) {
                                window.$JS_INTERFACE_NAME.onChatLayoutChanged(!!document.querySelector('#main'), false);
                            }
                            return;
                        }

                        if (!rootHtml.classList.contains('yv-mobile-fit')) {
                            rootHtml.classList.add('yv-mobile-fit');
                        }

                        var paneSide = document.querySelector('#pane-side');
                        var rawMainPane = document.querySelector('#main');
                        var mainPane = (rawMainPane && !isIdleDesktopSplash(rawMainPane) && !isElementHiddenByWhatsApp(rawMainPane))
                            ? rawMainPane
                            : null;
                        var navEl = findWorkspaceNavRail(paneSide);

                        // If neither #pane-side, #main, nor logged-in workspace nav exists, we are on QR / Phone Linking / Loading screen
                        if (!paneSide && !mainPane && !navEl) {
                            window.__yvWasLoggedInWorkspace = false;
                            clearDynamicRoles();
                            rootHtml.removeAttribute('data-yv-pane');
                            rootHtml.setAttribute('data-yv-login', '1');
                            if (window.$JS_INTERFACE_NAME) {
                                window.$JS_INTERFACE_NAME.onChatLayoutChanged(false, false);
                            }
                            return;
                        }

                        if (!window.__yvWasLoggedInWorkspace) {
                            window.__yvWasLoggedInWorkspace = true;
                            setTimeout(scheduleLayoutUpdate, 120);
                            setTimeout(scheduleLayoutUpdate, 500);
                            setTimeout(scheduleLayoutUpdate, 1200);
                        }

                        rootHtml.removeAttribute('data-yv-login');

                        var shell = null;
                        var contentHost = null;
                        var sideCol = null;
                        var mainCol = null;
                        var bestNav = null;

                        var navResult = findWorkspaceShellFromNav(navEl, paneSide, mainPane);
                        if (navResult) {
                            shell = navResult.shell;
                            bestNav = navResult.navCol;
                        }
                        if (paneSide && (!shell || !shell.contains(paneSide) || (mainPane && !shell.contains(mainPane)) || hasHorizontalSiblingColumn(shell))) {
                            var horizShell = findHorizontalShellFromSide(paneSide, null);
                            if (horizShell) {
                                shell = horizShell.shell;
                                sideCol = horizShell.sideCol;
                                bestNav = navEl ? findDirectChildContaining(shell, navEl) : null;
                                if (bestNav && bestNav === sideCol) bestNav = null;
                            }
                        }
                        if (!shell && paneSide && mainPane) {
                            var lca = findLowestCommonAncestor(paneSide, mainPane);
                            if (lca) {
                                shell = lca;
                                sideCol = findDirectChildContaining(shell, paneSide);
                                mainCol = findDirectChildContaining(shell, mainPane);
                            }
                        } else if (!shell && paneSide) {
                            var found = findHorizontalShellFromSide(paneSide, navEl);
                            if (found) {
                                shell = found.shell;
                                sideCol = found.sideCol;
                            } else if (navEl) {
                                var navLca = findLowestCommonAncestor(paneSide, navEl);
                                if (navLca && navLca !== document.body && navLca !== document.documentElement) {
                                    shell = navLca;
                                    sideCol = findDirectChildContaining(shell, paneSide);
                                    bestNav = findDirectChildContaining(shell, navEl);
                                    if (bestNav && bestNav === sideCol) bestNav = null;
                                }
                            }
                        }

                        if (!shell) {
                            var existingShell = document.querySelector('[data-yv-shell="1"]');
                            if (existingShell && document.body.contains(existingShell)) {
                                shell = existingShell;
                            }
                        }

                        var hasNonPaneSideSub = false;
                        var hasOpenDrawer = false;
                        var nestedRightDrawers = [];
                        var leftNavHost = null;

                        if (shell) {
                            if (!bestNav && navEl) {
                                var candNavCol = findDirectChildContaining(shell, navEl);
                                if (candNavCol && (!paneSide || !candNavCol.contains(paneSide)) && (!mainPane || !candNavCol.contains(mainPane))) {
                                    bestNav = candNavCol;
                                }
                            }

                            // Check if shell has a single content wrapper sibling next to bestNav that wraps both side and main
                            var paneRoot = shell;
                            if (bestNav) {
                                var nonNavKids = [];
                                for (var nk = 0; nk < shell.children.length; nk++) {
                                    var candKid = shell.children[nk];
                                    if (candKid !== bestNav && !isPortalOrEmptyMount(candKid) && !isElementHiddenByWhatsApp(candKid)) {
                                        nonNavKids.push(candKid);
                                    }
                                }
                                if (nonNavKids.length === 1 && nonNavKids[0].children && nonNavKids[0].children.length >= 2) {
                                    contentHost = nonNavKids[0];
                                    paneRoot = contentHost;
                                }
                            }

                            if (!mainCol && mainPane) {
                                mainCol = findDirectChildContaining(paneRoot, mainPane);
                            }
                            if (!sideCol && paneSide) {
                                sideCol = findDirectChildContaining(paneRoot, paneSide);
                            }
                            if (sideCol && mainCol && sideCol === mainCol) {
                                mainCol = null;
                            }

                            // Unwrap if sideCol wraps BOTH navEl and paneSide side-by-side inside a shared left wrapper
                            if (sideCol && navEl && !bestNav && sideCol.contains(navEl)) {
                                var lcaNavSide = findLowestCommonAncestor(paneSide, navEl);
                                if (lcaNavSide && sideCol.contains(lcaNavSide)) {
                                    var innerNavCol = findDirectChildContaining(lcaNavSide, navEl);
                                    var innerSideCol = findDirectChildContaining(lcaNavSide, paneSide);
                                    if (innerNavCol && innerSideCol && innerNavCol !== innerSideCol) {
                                        leftNavHost = lcaNavSide;
                                        bestNav = innerNavCol;
                                        sideCol = innerSideCol;
                                    }
                                }
                            }

                            var activeTab = detectSelectedNavTab(bestNav || navEl);
                            var paneKids = paneRoot.children;
                            var activeDrawers = [];
                            for (var s = 0; s < paneKids.length; s++) {
                                var sc = paneKids[s];
                                if (sc === bestNav || sc === mainCol || (leftNavHost && sc.contains(leftNavHost))) continue;
                                if (isPortalOrEmptyMount(sc) || isElementHiddenByWhatsApp(sc)) continue;
                                if (!isIdleDesktopSplash(sc)) {
                                    activeDrawers.push(sc);
                                }
                            }

                            if (activeDrawers.length > 0) {
                                var nonPaneSideDrawer = null;
                                for (var ad = activeDrawers.length - 1; ad >= 0; ad--) {
                                    var dEl = activeDrawers[ad];
                                    if (!paneSide || !dEl.contains(paneSide)) {
                                        if (!isConversationDetailPanel(dEl, paneSide) && hasRealDrawerControls(dEl)) {
                                            nonPaneSideDrawer = dEl;
                                            break;
                                        }
                                    }
                                }
                                if (activeTab !== 'chats' && nonPaneSideDrawer) {
                                    sideCol = nonPaneSideDrawer;
                                } else if (!sideCol) {
                                    sideCol = nonPaneSideDrawer || activeDrawers[0];
                                }
                            }

                            if (!mainCol && mainPane) {
                                mainCol = findDirectChildContaining(paneRoot, mainPane);
                                if (mainCol === sideCol) mainCol = null;
                            }

                            if (sideCol) {
                                hasNonPaneSideSub = resolveNestedSplitInsideSide(sideCol, activeTab, paneSide);
                            }
                            if (mainCol && mainPane) {
                                detectNestedRightDrawers(mainCol, mainPane, nestedRightDrawers);
                            }
                        }

                        var detailPresent = !!mainCol;
                        var mainHeaderTitleEl = mainPane && mainPane.querySelector ? mainPane.querySelector('header [data-testid="conversation-info-header-chat-title"], header span[title]') : null;
                        var mainSig = mainHeaderTitleEl ? (mainHeaderTitleEl.getAttribute('title') || mainHeaderTitleEl.textContent || '').trim() : '';
                        var recentChatClick = (Date.now() - (window.__yvLastChatClickMs || 0)) < 4000;
                        if (hasNonPaneSideSub && !window.__yvLastNonPaneSub) {
                            window.__yvPreferSubOverMain = true;
                        } else if (!hasNonPaneSideSub) {
                            window.__yvPreferSubOverMain = false;
                        }
                        window.__yvLastNonPaneSub = !!hasNonPaneSideSub;

                        if (detailPresent && (!window.__yvLastMainPresent || (recentChatClick && mainSig && window.__yvLastMainSignature && mainSig !== window.__yvLastMainSignature))) {
                            window.__yvForceChatList = false;
                            window.__yvPreferSubOverMain = false;
                        }
                        window.__yvLastMainPresent = detailPresent;
                        if (mainSig) window.__yvLastMainSignature = mainSig;

                        if (shell && (sideCol || mainCol || bestNav)) {
                            if (shell.getAttribute('data-yv-shell') !== '1') {
                                clearDynamicRoles();
                                shell.setAttribute('data-yv-shell', '1');
                            }
                            var assignedRoles = [];
                            if (bestNav) {
                                setRoleAttr(bestNav, 'nav');
                                if (bestNav.getAttribute('data-yv-nav-root') !== '1') {
                                    bestNav.setAttribute('data-yv-nav-root', '1');
                                }
                                assignedRoles.push(bestNav);
                                var navBtns = bestNav.querySelectorAll('button, [role="button"], [role="tab"]');
                                for (var nb = 0; nb < navBtns.length; nb++) {
                                    var ancestor = navBtns[nb].parentElement;
                                    while (ancestor && ancestor !== bestNav && bestNav.contains(ancestor)) {
                                        if (ancestor.getAttribute('data-yv-nav-row') !== '1') {
                                            ancestor.setAttribute('data-yv-nav-row', '1');
                                        }
                                        ancestor = ancestor.parentElement;
                                    }
                                }
                                var navSeps = bestNav.querySelectorAll('hr, [role="separator"]');
                                for (var nsp = 0; nsp < navSeps.length; nsp++) {
                                    if (navSeps[nsp].getAttribute('data-yv-nav-sep') !== '1') {
                                        navSeps[nsp].setAttribute('data-yv-nav-sep', '1');
                                    }
                                }
                                var navDirectDivs = bestNav.children;
                                for (var ndd = 0; ndd < navDirectDivs.length; ndd++) {
                                    var nChild = navDirectDivs[ndd];
                                    if (!nChild.querySelector || !nChild.querySelector('button, [role="button"], [role="tab"]')) {
                                        if (nChild.getAttribute('data-yv-nav-sep') !== '1') {
                                            nChild.setAttribute('data-yv-nav-sep', '1');
                                        }
                                    } else if (nChild.hasAttribute('data-yv-nav-sep')) {
                                        nChild.removeAttribute('data-yv-nav-sep');
                                    }
                                }
                            }
                            if (leftNavHost) {
                                setRoleAttr(leftNavHost, 'content');
                                if (leftNavHost.getAttribute('data-yv-has-nav') !== '1') {
                                    leftNavHost.setAttribute('data-yv-has-nav', '1');
                                }
                                assignedRoles.push(leftNavHost);
                            } else if (contentHost) {
                                setRoleAttr(contentHost, 'content');
                                if (contentHost.hasAttribute('data-yv-has-nav')) {
                                    contentHost.removeAttribute('data-yv-has-nav');
                                }
                                assignedRoles.push(contentHost);
                            }
                            if (sideCol) {
                                setRoleAttr(sideCol, 'side');
                                assignedRoles.push(sideCol);
                            }
                            if (mainCol) {
                                setRoleAttr(mainCol, 'main');
                                assignedRoles.push(mainCol);
                            }

                            var hostLists = contentHost ? [contentHost.children, shell.children] : [shell.children];
                            for (var hl = 0; hl < hostLists.length; hl++) {
                                var hostKids = hostLists[hl];
                                for (var ck = 0; ck < hostKids.length; ck++) {
                                    var cChild = hostKids[ck];
                                    if (cChild === bestNav || cChild === sideCol || cChild === mainCol || cChild === contentHost || cChild === leftNavHost || (leftNavHost && cChild.contains(leftNavHost))) continue;
                                    if (isPortalOrEmptyMount(cChild)) {
                                        if (cChild.hasAttribute('data-yv-role')) {
                                            cChild.removeAttribute('data-yv-role');
                                        }
                                        continue;
                                    }
                                    var isDialogHost = cChild.getAttribute('role') === 'dialog' ||
                                        !!(cChild.querySelector && cChild.querySelector('[role="dialog"], [data-animate-modal-popup="true"]'));
                                    if (isDialogHost) continue;
                                    if (isIdleDesktopSplash(cChild)) {
                                        if (sideCol || mainCol) {
                                            setRoleAttr(cChild, 'splash');
                                            assignedRoles.push(cChild);
                                        }
                                    } else if (hl === 0 && isActiveDrawerCandidate(cChild, paneSide)) {
                                        setRoleAttr(cChild, 'drawer');
                                        ensureOpaqueDrawerSurface(cChild);
                                        assignedRoles.push(cChild);
                                        hasOpenDrawer = true;
                                    }
                                }
                            }

                            for (var nd = 0; nd < nestedRightDrawers.length; nd++) {
                                setRoleAttr(nestedRightDrawers[nd], 'drawer');
                                ensureOpaqueDrawerSurface(nestedRightDrawers[nd]);
                                assignedRoles.push(nestedRightDrawers[nd]);
                                hasOpenDrawer = true;
                            }

                            var existingTopRoles = document.querySelectorAll('[data-yv-role]');
                            for (var tr = 0; tr < existingTopRoles.length; tr++) {
                                var rEl = existingTopRoles[tr];
                                var rName = rEl.getAttribute('data-yv-role');
                                if (rName === 'subactive' || rName === 'subhidden' || rName === 'promo') continue;
                                if (assignedRoles.indexOf(rEl) === -1) {
                                    rEl.removeAttribute('data-yv-role');
                                    rEl.removeAttribute('data-yv-has-nav');
                                }
                            }

                            if (sideCol) {
                                tagWindowsDownloadPromo(sideCol, paneSide);
                            }

                            var desiredPane = (mainCol && !window.__yvForceChatList && !window.__yvPreferSubOverMain) ? 'chat' : 'chats';
                            if (rootHtml.getAttribute('data-yv-pane') !== desiredPane) {
                                rootHtml.setAttribute('data-yv-pane', desiredPane);
                            }
                        } else {
                            hasOpenDrawer = false;
                            rootHtml.removeAttribute('data-yv-pane');
                        }

                        var visibleModal = hasVisibleOverlayModal();
                        var activePane = rootHtml.getAttribute('data-yv-pane');
                        var hasOverlay = !!hasOpenDrawer || !!hasNonPaneSideSub || !!visibleModal;
                        var showNativeBack = isNarrow && activePane === 'chat' && !!mainCol && !hasOpenDrawer && !visibleModal;
                        if (isNarrow && activePane === 'chat' && mainPane) {
                            fitMainMessageRows(mainPane);
                        }
                        if (isNarrow) {
                            clampFloatingMenus();
                        }
                        syncNativeBackButton(showNativeBack, mainPane);
                        var nextHasOpen = detailPresent || hasOverlay;
                        var nextShowingList = !hasOpenDrawer && !visibleModal && !hasNonPaneSideSub && activePane !== 'chat';
                        var nextLayoutKey = (nextHasOpen ? '1' : '0') + ':' + (nextShowingList ? '1' : '0');
                        if (window.$JS_INTERFACE_NAME && window.__yvLastNotifiedLayoutKey !== nextLayoutKey) {
                            window.__yvLastNotifiedLayoutKey = nextLayoutKey;
                            window.$JS_INTERFACE_NAME.onChatLayoutChanged(nextHasOpen, nextShowingList);
                        }
                        if (isLoggedInWorkspacePresent() && !window.__yvLoginCapturedOnce) {
                            window.__yvLoginCapturedOnce = true;
                            captureSessionSnapshot(true);
                        }
                    } catch (e) {} finally {
                        if (window.__yvLayoutObserver && window.__yvLayoutObserver.takeRecords) {
                            try { window.__yvLayoutObserver.takeRecords(); } catch (err) {}
                        }
                        window.__yvInLayoutUpdate = false;
                    }
                }

                function scheduleLayoutUpdate() {
                    if (window.__yvLayoutTimer) return;
                    window.__yvLayoutTimer = setTimeout(function() {
                        window.__yvLayoutTimer = null;
                        updateResponsiveLayout();
                    }, 90);
                }

                document.addEventListener('click', function(ev) {
                    if (!ev.target || !ev.target.closest) return;
                    if (ev.target.closest('#__yv_native_back_btn')) return;
                    var navTarget = ev.target.closest('[data-yv-role="nav"], header');
                    if (navTarget && !ev.target.closest('#main') && !ev.target.closest('#pane-side') && !ev.target.closest('[data-yv-role="drawer"]')) {
                        var btn = ev.target.closest('button, [role="button"], [role="tab"]');
                        if (btn) {
                            var tab = classifyTabLabel(getNavButtonLabel(btn));
                            if (tab) {
                                window.__yvActiveTabHint = tab;
                            }
                            if (tab !== 'meta') {
                                window.__yvForceChatList = true;
                                window.__yvPreferSubOverMain = true;
                            } else {
                                window.__yvForceChatList = false;
                                window.__yvPreferSubOverMain = false;
                            }
                        }
                        setTimeout(updateResponsiveLayout, 40);
                        setTimeout(updateResponsiveLayout, 160);
                        setTimeout(updateResponsiveLayout, 400);
                        return;
                    }
                    if (ev.target.closest('#pane-side') || ev.target.closest('[data-yv-role="side"]') || ev.target.closest('[data-yv-role="drawer"]')) {
                        var isSearchOrHeaderControl = ev.target.closest(
                            'header, input, textarea, [contenteditable="true"], [role="textbox"], [role="search"], [role="searchbox"], ' +
                            '[role="tab"], [role="tablist"], [aria-label*="Back" i], [aria-label*="Close" i], [aria-label*="Search" i], ' +
                            '[data-testid*="search" i], [data-icon*="search" i], [data-icon*="archive" i], [data-testid*="archive" i], ' +
                            '[data-icon="x"], [data-icon="x-alt"], [data-icon*="filter" i]'
                        );
                        var btnCheck = ev.target.closest('button, [role="button"]');
                        var btnText = btnCheck ? ((btnCheck.getAttribute('aria-label') || '') + ' ' + (btnCheck.innerText || '')).trim() : '';
                        var isArchiveOrFilterButton = !!(btnCheck && !ev.target.closest('[data-id]') &&
                            /\b(archived|locked chats|all|unread|favorites|favourites|groups)\b/i.test(btnText));
                        var rowHit = ev.target.closest('[role="row"], [role="listitem"], [role="option"], [data-testid*="cell-frame" i], [data-id]');
                        if (rowHit && !isArchiveOrFilterButton && /\barchived\b/i.test((rowHit.innerText || '').trim()) && !rowHit.querySelector('[data-id]')) {
                            isArchiveOrFilterButton = true;
                        }
                        if (isArchiveOrFilterButton) {
                            window.__yvPreferSubOverMain = true;
                        } else if ((!isSearchOrHeaderControl && rowHit) || (!isSearchOrHeaderControl && !btnCheck && !document.querySelector('#main'))) {
                            window.__yvLastChatClickMs = Date.now();
                            window.__yvForceChatList = false;
                            window.__yvPreferSubOverMain = false;
                        }
                        setTimeout(updateResponsiveLayout, 70);
                        setTimeout(updateResponsiveLayout, 260);
                        return;
                    }
                    if (ev.target.closest('#main')) {
                        setTimeout(updateResponsiveLayout, 70);
                        setTimeout(updateResponsiveLayout, 240);
                    }
                }, true);

                window.__yvScheduleLayoutUpdate = scheduleLayoutUpdate;
                window.__yvUpdateLayoutNow = updateResponsiveLayout;

                function dispatchEscapeTo(targetEl) {
                    try {
                        var esc = new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true });
                        if (targetEl && targetEl !== document) {
                            targetEl.dispatchEvent(esc);
                        } else {
                            document.dispatchEvent(esc);
                        }
                    } catch (e) {}
                }

                window.__yvShowChatList = function() {
                    var rootHtml = document.documentElement;
                    var openPopups = document.querySelectorAll('[data-animate-dropdown="true"], [role="menu"], [role="listbox"]');
                    for (var pi = 0; pi < openPopups.length; pi++) {
                        if (isElementVisibleInViewport(openPopups[pi])) {
                            dispatchEscapeTo(openPopups[pi]);
                            setTimeout(updateResponsiveLayout, 60);
                            return;
                        }
                    }
                    var openModal = hasVisibleOverlayModal();
                    if (openModal && isElementVisibleInViewport(openModal)) {
                        var modalClose = openModal.querySelector('[data-icon="x"], [data-icon="close"], [data-icon*="back" i], [aria-label*="Close" i], [aria-label*="Back" i]');
                        if (modalClose) {
                            safeClickElement(modalClose.closest('button, [role="button"]') || modalClose);
                        } else {
                            dispatchEscapeTo(openModal);
                        }
                        setTimeout(updateResponsiveLayout, 80);
                        setTimeout(updateResponsiveLayout, 260);
                        return;
                    }
                    var openDrawer = document.querySelector('[data-yv-role="drawer"]');
                    if (openDrawer && isElementVisibleInViewport(openDrawer)) {
                        var drawerClose = openDrawer.querySelector('[data-icon="x"], [data-icon="close"], [data-icon*="back" i], [aria-label*="Close" i], [aria-label*="Back" i]');
                        if (drawerClose) {
                            safeClickElement(drawerClose.closest('button, [role="button"]') || drawerClose);
                        } else {
                            dispatchEscapeTo(openDrawer);
                        }
                        setTimeout(updateResponsiveLayout, 80);
                        setTimeout(updateResponsiveLayout, 260);
                        return;
                    }
                    var currentPane = rootHtml.getAttribute('data-yv-pane');
                    var rawMainEl = document.querySelector('#main');
                    if (currentPane === 'chat' || (rawMainEl && isElementVisibleInViewport(rawMainEl))) {
                        try {
                            if (document.activeElement && document.activeElement !== document.body && typeof document.activeElement.blur === 'function') {
                                document.activeElement.blur();
                            }
                        } catch (e) {}
                        window.__yvForceChatList = true;
                        updateResponsiveLayout();
                        dispatchEscapeTo(rawMainEl || document);
                        setTimeout(updateResponsiveLayout, 80);
                        return;
                    }
                    var subActive = document.querySelector('[data-yv-role="subactive"]');
                    var paneSideEl = document.querySelector('#pane-side');
                    if (subActive && (!paneSideEl || (subActive !== paneSideEl && !subActive.contains(paneSideEl)))) {
                        var subClose = subActive.querySelector('[data-icon*="back" i], [data-icon="x"], [data-icon="close"], [aria-label*="Back" i], [aria-label*="Close" i], header button, header [role="button"]');
                        if (subClose) {
                            safeClickElement(subClose.closest('button, [role="button"]') || subClose);
                            window.__yvActiveTabHint = 'chats';
                            window.__yvPreferSubOverMain = false;
                            setTimeout(updateResponsiveLayout, 80);
                            setTimeout(updateResponsiveLayout, 260);
                            return;
                        }
                    }
                    window.__yvForceChatList = true;
                    updateResponsiveLayout();
                };

                window.__yvSetAutoFit = function(enabled) {
                    window.__yvAutoFit = !!enabled;
                    updateResponsiveLayout();
                    setTimeout(updateResponsiveLayout, 180);
                };

                window.addEventListener('resize', scheduleLayoutUpdate);

                window.__yvEnsureBridgeObservers();
                updateResponsiveLayout();
                setTimeout(updateResponsiveLayout, 150);
                setTimeout(updateResponsiveLayout, 550);
                setTimeout(updateResponsiveLayout, 1300);
            })();
        """.trimIndent()
    }
}
