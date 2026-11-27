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
                            margin: 0 !important;
                            padding: 0 !important;
                        }
                        html.yv-mobile-fit #app,
                        html.yv-mobile-fit #app > div,
                        html.yv-mobile-fit .app-wrapper-web,
                        html.yv-mobile-fit [data-testid="app-wrapper"],
                        html.yv-mobile-fit .two,
                        html.yv-mobile-fit [data-yv-shell="1"],
                        html.yv-mobile-fit [data-yv-role="side"],
                        html.yv-mobile-fit [data-yv-role="main"],
                        html.yv-mobile-fit #pane-side,
                        html.yv-mobile-fit #main {
                            min-width: 0 !important;
                            max-width: 100vw !important;
                        }
                        html.yv-mobile-fit #app,
                        html.yv-mobile-fit #app > div,
                        html.yv-mobile-fit .app-wrapper-web,
                        html.yv-mobile-fit .two {
                            width: 100% !important;
                            height: 100% !important;
                            padding: 0 !important;
                            margin: 0 !important;
                            top: 0 !important;
                        }
                        html.yv-mobile-fit [data-yv-role="promo"] {
                            display: none !important;
                        }
                        /* Chat List Screen (looks like WhatsApp mobile home tab) */
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-shell="1"] {
                            display: flex !important;
                            flex-direction: column !important;
                            width: 100vw !important;
                            height: 100% !important;
                            overflow: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] {
                            order: 1 !important;
                            position: relative !important;
                            left: auto !important;
                            flex: 1 1 auto !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: auto !important;
                            min-height: 0 !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 1 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] {
                            order: 2 !important;
                            position: relative !important;
                            left: auto !important;
                            flex: 0 0 54px !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: 54px !important;
                            min-height: 54px !important;
                            max-height: 54px !important;
                            display: flex !important;
                            flex-direction: row !important;
                            align-items: center !important;
                            justify-content: space-between !important;
                            padding: 0 8px !important;
                            box-sizing: border-box !important;
                            border-right: none !important;
                            border-top: 1px solid rgba(128, 128, 128, 0.2) !important;
                            overflow-x: auto !important;
                            overflow-y: hidden !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 2 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] > div {
                            display: flex !important;
                            flex-direction: row !important;
                            align-items: center !important;
                            justify-content: space-around !important;
                            width: auto !important;
                            height: 100% !important;
                            padding: 0 !important;
                            margin: 0 !important;
                            gap: 2px !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] > div > div {
                            display: flex !important;
                            flex-direction: row !important;
                            align-items: center !important;
                            gap: 2px !important;
                            margin: 0 !important;
                            padding: 0 !important;
                        }
                        /* Active Chat Screen (100% full-width conversation like WhatsApp mobile) */
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-shell="1"] {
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
                        html.yv-mobile-fit[data-yv-pane="chat"] #main,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer {
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer {
                            padding-left: 8px !important;
                            padding-right: 8px !important;
                        }
                        /* Keep inactive panes out of layout flow without breaking React/Virtualizer metrics */
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="side"],
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="nav"],
                        html.yv-mobile-fit[data-yv-pane="chat"] [data-yv-role="splash"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="main"],
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="splash"] {
                            position: fixed !important;
                            left: -200vw !important;
                            top: 0 !important;
                            width: 100vw !important;
                            height: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            visibility: hidden !important;
                            pointer-events: none !important;
                            z-index: -1 !important;
                        }
                    `;
                    document.head && document.head.appendChild(style);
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

                function findHorizontalShellFromSide(paneSide) {
                    var curr = paneSide;
                    while (curr && curr.parentElement && curr.parentElement !== document.body && curr.parentElement !== document.documentElement) {
                        var parent = curr.parentElement;
                        if (parent.children.length >= 2) {
                            var style = window.getComputedStyle(parent);
                            var isHorizFlex = (style.display === 'flex' || style.display === 'inline-flex') &&
                                (style.flexDirection === 'row' || style.flexDirection === 'row-reverse');
                            var isGrid = style.display === 'grid' || style.display === 'inline-grid';
                            if (isHorizFlex || isGrid) {
                                return { shell: parent, sideCol: curr };
                            }
                            var currRect = curr.getBoundingClientRect();
                            for (var i = 0; i < parent.children.length; i++) {
                                var sib = parent.children[i];
                                if (sib === curr) continue;
                                var sibRect = sib.getBoundingClientRect();
                                if (sibRect.width > 24 && currRect.width > 24 &&
                                    (sibRect.right <= currRect.left + 12 || currRect.right <= sibRect.left + 12)) {
                                    return { shell: parent, sideCol: curr };
                                }
                            }
                        }
                        curr = parent;
                    }
                    return null;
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
                }

                function updateResponsiveLayout() {
                    try {
                        ensureViewportMeta(window.__yvAutoFit);
                        ensureResponsiveStyleTag();
                        var rootHtml = document.documentElement;
                        var isNarrow = !!window.__yvAutoFit && window.innerWidth < 740;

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
                        var mainPresent = !!mainPane;

                        if (mainPresent && !window.__yvLastMainPresent) {
                            window.__yvForceChatList = false;
                        }
                        window.__yvLastMainPresent = mainPresent;

                        var shell = null;
                        var sideCol = null;
                        var mainCol = null;

                        if (paneSide && mainPane) {
                            shell = findLowestCommonAncestor(paneSide, mainPane);
                            if (shell) {
                                sideCol = findDirectChildContaining(shell, paneSide);
                                mainCol = findDirectChildContaining(shell, mainPane);
                            }
                        } else if (paneSide) {
                            var found = findHorizontalShellFromSide(paneSide);
                            if (found) {
                                shell = found.shell;
                                sideCol = found.sideCol;
                            }
                        }

                        if (shell && sideCol) {
                            if (shell.getAttribute('data-yv-shell') !== '1') {
                                clearDynamicRoles();
                                shell.setAttribute('data-yv-shell', '1');
                            }
                            setRoleAttr(sideCol, 'side');
                            if (mainCol) {
                                setRoleAttr(mainCol, 'main');
                            }

                            var sideLeft = sideCol.getBoundingClientRect().left;
                            var children = shell.children;
                            for (var k = 0; k < children.length; k++) {
                                var child = children[k];
                                if (child === sideCol || child === mainCol) continue;
                                var role = child.getAttribute('data-yv-role');
                                if (role === 'nav' || role === 'splash') continue;
                                var cRect = child.getBoundingClientRect();
                                var isLeftRail = (child.tagName === 'HEADER' ||
                                    (cRect.width > 0 && cRect.width <= 110) ||
                                    (sideLeft >= -10 && cRect.left < sideLeft)) &&
                                    !child.querySelector('#main');
                                setRoleAttr(child, isLeftRail ? 'nav' : 'splash');
                            }

                            tagWindowsDownloadPromo(sideCol, paneSide);

                            var desiredPane = (mainCol && !window.__yvForceChatList) ? 'chat' : 'chats';
                            if (rootHtml.getAttribute('data-yv-pane') !== desiredPane) {
                                rootHtml.setAttribute('data-yv-pane', desiredPane);
                            }
                        } else {
                            // Still on QR login or "Loading your encrypted messages..." screen -> keep untouched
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
                    setTimeout(updateResponsiveLayout, 180);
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
