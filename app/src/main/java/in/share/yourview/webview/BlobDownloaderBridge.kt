package `in`.share.yourview.webview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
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

class BlobDownloaderBridge(
    private val context: Context,
    private val accountIndex: Int,
    private val onCaptured: (WhatsAppBlobCapture) -> Unit,
    private val onChatPaneStateChanged: (hasOpenChat: Boolean, showingChatList: Boolean) -> Unit = { _, _ -> },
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
            return "window.__yvScanActiveChatMedia && window.__yvScanActiveChatMedia();"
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
                if (window.__yvBridgeInstalled) return;
                window.__yvBridgeInstalled = true;
                window.__yvBlobMeta = window.__yvBlobMeta || {};
                window.__yvProtectedBlobs = window.__yvProtectedBlobs || {};
                window.__yvAutoFit = true;
                window.__yvForceChatList = false;
                window.__yvLastMainPresent = false;
                window.__yvLayoutTimer = null;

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
                            }, 8000);
                            return;
                        }
                        // Allow normal immediate revocation for stickers/avatars so sync never leaks memory
                        try { delete window.__yvBlobMeta[url]; } catch (e) {}
                        return origRevokeObjectURL.apply(this, arguments);
                    };
                }

                window.__yvFetchAndBridgeBlob = function(blobUrl, suggestedName, suggestedMime) {
                    if (!window.$JS_INTERFACE_NAME || !blobUrl) return;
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

                var origAnchorClick = HTMLAnchorElement.prototype.click;
                HTMLAnchorElement.prototype.click = function() {
                    try {
                        var href = this.getAttribute('href') || this.href || '';
                        if (href.indexOf('blob:') === 0) {
                            var dlName = this.download || this.getAttribute('download') || '';
                            window.__yvFetchAndBridgeBlob(href, dlName, '');
                            return;
                        }
                    } catch (e) {}
                    return origAnchorClick.apply(this, arguments);
                };

                var origWindowOpen = window.open;
                window.open = function(url) {
                    try {
                        if (typeof url === 'string' && url.indexOf('blob:') === 0) {
                            window.__yvFetchAndBridgeBlob(url, '', '');
                            return null;
                        }
                    } catch (e) {}
                    return origWindowOpen ? origWindowOpen.apply(this, arguments) : null;
                };

                document.addEventListener('click', function(ev) {
                    var anchor = ev.target && ev.target.closest ? ev.target.closest('a') : null;
                    if (!anchor) return;
                    var href = anchor.getAttribute('href') || '';
                    if (href.indexOf('blob:') === 0) {
                        ev.preventDefault();
                        ev.stopPropagation();
                        var dlName = anchor.getAttribute('download') || '';
                        window.__yvFetchAndBridgeBlob(href, dlName, '');
                    }
                }, true);

                window.__yvScanActiveChatMedia = function() {
                    var root = document.querySelector('#main') || document.body;
                    if (!root) {
                        window.$JS_INTERFACE_NAME.onCaptureError('Open a WhatsApp chat first to grab files.');
                        return;
                    }
                    var seen = {};
                    var targets = [];
                    var els = root.querySelectorAll('img[src^="blob:"], video[src^="blob:"], audio[src^="blob:"], source[src^="blob:"]');
                    els.forEach(function(el) {
                        var src = el.getAttribute('src') || el.src || '';
                        if (!src || seen[src]) return;
                        if (el.tagName === 'IMG') {
                            var rect = el.getBoundingClientRect();
                            if (rect.width > 0 && rect.width < 64 && rect.height < 64) return;
                        }
                        seen[src] = true;
                        var alt = (el.getAttribute('alt') || '').trim();
                        targets.push({ url: src, name: alt });
                    });
                    if (targets.length === 0) {
                        window.$JS_INTERFACE_NAME.onCaptureError('No loaded media found in view. Tap Download on documents/PDFs or scroll media into view.');
                        return;
                    }
                    targets.forEach(function(item) {
                        window.__yvFetchAndBridgeBlob(item.url, item.name, '');
                    });
                };

                function ensureViewportMeta(autoFit) {
                    var desired = autoFit
                        ? 'width=device-width, initial-scale=1.0, maximum-scale=3.0, user-scalable=yes'
                        : 'width=1024, initial-scale=0.5, maximum-scale=3.0, user-scalable=yes';
                    var meta = document.querySelector('meta[name="viewport"]');
                    if (!meta) {
                        meta = document.createElement('meta');
                        meta.name = 'viewport';
                        document.head && document.head.appendChild(meta);
                    }
                    if (meta.content !== desired) {
                        meta.content = desired;
                    }
                }

                function ensureResponsiveStyleTag() {
                    if (document.getElementById('__yv_responsive_css')) return;
                    var style = document.createElement('style');
                    style.id = '__yv_responsive_css';
                    style.textContent = `
                        html.yv-mobile-fit, html.yv-mobile-fit body {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            overflow-x: hidden !important;
                        }
                        html.yv-mobile-fit #app,
                        html.yv-mobile-fit #app > div,
                        html.yv-mobile-fit .app-wrapper-web,
                        html.yv-mobile-fit [data-testid="app-wrapper"],
                        html.yv-mobile-fit .two {
                            min-width: 0 !important;
                            max-width: 100vw !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"],
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="main"] {
                            flex: 1 1 100% !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="side"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="main"] {
                            flex: 0 0 0 !important;
                            width: 0 !important;
                            min-width: 0 !important;
                            max-width: 0 !important;
                            overflow: hidden !important;
                            opacity: 0 !important;
                            pointer-events: none !important;
                        }
                    `;
                    document.head && document.head.appendChild(style);
                }

                function findPaneColumn(el, stopAncestor) {
                    var curr = el;
                    while (curr && curr.parentElement && curr.parentElement !== stopAncestor) {
                        var parentStyle = window.getComputedStyle(curr.parentElement);
                        if ((parentStyle.display === 'flex' || parentStyle.display === 'grid') &&
                            curr.parentElement.children.length >= 2) {
                            return curr;
                        }
                        curr = curr.parentElement;
                    }
                    return el;
                }

                function updateResponsiveLayout() {
                    try {
                        ensureViewportMeta(window.__yvAutoFit);
                        ensureResponsiveStyleTag();
                        var rootHtml = document.documentElement;
                        var isNarrow = window.__yvAutoFit && window.innerWidth < 740;

                        if (!isNarrow) {
                            if (rootHtml.classList.contains('yv-mobile-fit')) {
                                rootHtml.classList.remove('yv-mobile-fit');
                            }
                            rootHtml.removeAttribute('data-yv-pane');
                            if (window.$JS_INTERFACE_NAME) {
                                window.$JS_INTERFACE_NAME.onChatLayoutChanged(!!document.querySelector('#main'), false);
                            }
                            return;
                        }

                        if (!rootHtml.classList.contains('yv-mobile-fit')) {
                            rootHtml.classList.add('yv-mobile-fit');
                        }

                        var paneSide = document.querySelector('#pane-side');
                        var mainPane = document.querySelector('#main');
                        var appRoot = document.querySelector('#app') || document.body;

                        var mainPresent = !!mainPane;
                        if (mainPresent && !window.__yvLastMainPresent) {
                            window.__yvForceChatList = false;
                        }
                        window.__yvLastMainPresent = mainPresent;

                        if (paneSide && mainPane) {
                            var sideCol = findPaneColumn(paneSide, appRoot);
                            var mainCol = findPaneColumn(mainPane, appRoot);
                            if (sideCol !== mainCol) {
                                if (sideCol.getAttribute('data-yv-role') !== 'side') {
                                    sideCol.setAttribute('data-yv-role', 'side');
                                }
                                if (mainCol.getAttribute('data-yv-role') !== 'main') {
                                    mainCol.setAttribute('data-yv-role', 'main');
                                }
                                var desiredPane = window.__yvForceChatList ? 'chats' : 'chat';
                                if (rootHtml.getAttribute('data-yv-pane') !== desiredPane) {
                                    rootHtml.setAttribute('data-yv-pane', desiredPane);
                                }
                            }
                        } else if (paneSide) {
                            var onlySideCol = findPaneColumn(paneSide, appRoot);
                            if (onlySideCol.getAttribute('data-yv-role') !== 'side') {
                                onlySideCol.setAttribute('data-yv-role', 'side');
                            }
                            if (rootHtml.getAttribute('data-yv-pane') !== 'chats') {
                                rootHtml.setAttribute('data-yv-pane', 'chats');
                            }
                        } else {
                            // Still on QR login or "Loading your encrypted messages..." screen -> don't hide anything!
                            rootHtml.removeAttribute('data-yv-pane');
                        }

                        if (window.$JS_INTERFACE_NAME) {
                            window.$JS_INTERFACE_NAME.onChatLayoutChanged(mainPresent, window.__yvForceChatList);
                        }
                    } catch (e) {}
                }

                function scheduleLayoutUpdate() {
                    if (window.__yvLayoutTimer) return;
                    window.__yvLayoutTimer = setTimeout(function() {
                        window.__yvLayoutTimer = null;
                        updateResponsiveLayout();
                    }, 180);
                }

                document.addEventListener('click', function(ev) {
                    if (ev.target && ev.target.closest && ev.target.closest('#pane-side')) {
                        window.__yvForceChatList = false;
                        setTimeout(updateResponsiveLayout, 80);
                    }
                }, true);

                window.__yvShowChatList = function() {
                    window.__yvForceChatList = true;
                    updateResponsiveLayout();
                };

                window.__yvSetAutoFit = function(enabled) {
                    window.__yvAutoFit = !!enabled;
                    updateResponsiveLayout();
                };

                window.addEventListener('resize', scheduleLayoutUpdate);

                var observer = new MutationObserver(scheduleLayoutUpdate);
                if (document.body) {
                    observer.observe(document.body, { childList: true, subtree: true });
                }
                updateResponsiveLayout();
            })();
        """.trimIndent()
    }
}
