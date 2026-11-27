package `in`.share.yourview.webview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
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

        fun buildTriggerDocDownloadScript(docIndex: Int?, msgDataId: String?, scrollY: Int? = null): String {
            val safeId = escapeJs(msgDataId.orEmpty())
            val idxVal = docIndex ?: -1
            val syVal = scrollY ?: -1
            return "window.__yvTriggerDocDownload && window.__yvTriggerDocDownload($idxVal, '$safeId', $syVal);"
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
                var nonDocBtnRe = /forward|react|emoji|smiley|reply|star|context|menu|info/i;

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

                function findDocClickTarget(row) {
                    var dlBtn = row.querySelector('[data-icon*="download" i], [aria-label*="download" i], [title*="download" i]');
                    if (dlBtn) {
                        return dlBtn.closest('button, [role="button"], a') || dlBtn;
                    }
                    var docCard = row.querySelector('[data-testid*="document" i]');
                    if (docCard) {
                        var cardBtn = docCard.closest('button, [role="button"], a') || docCard.querySelector('button, [role="button"], a') || docCard;
                        if (cardBtn) return cardBtn;
                    }
                    var candidates = row.querySelectorAll('button, [role="button"], a');
                    var docTitle = extractDocTitleFromRow(row);
                    for (var i = 0; i < candidates.length; i++) {
                        var c = candidates[i];
                        var label = (c.getAttribute('aria-label') || '') + ' ' + (c.getAttribute('title') || '');
                        var iconEl = c.querySelector('[data-icon]');
                        var iconName = iconEl ? (iconEl.getAttribute('data-icon') || '') : '';
                        if (nonDocBtnRe.test(label) || nonDocBtnRe.test(iconName)) continue;
                        var cText = (c.innerText || c.textContent || '').trim();
                        if ((docTitle && cText.indexOf(docTitle) !== -1) ||
                            docMetaRe.test(cText) ||
                            /document|pdf|download/i.test(iconName) ||
                            /document|pdf/i.test(label)) {
                            return c;
                        }
                    }
                    for (var j = 0; j < candidates.length; j++) {
                        var fb = candidates[j];
                        var fbLabel = (fb.getAttribute('aria-label') || '') + ' ' + (fb.getAttribute('title') || '');
                        var fbIcon = fb.querySelector('[data-icon]');
                        var fbIconName = fbIcon ? (fbIcon.getAttribute('data-icon') || '') : '';
                        if (nonDocBtnRe.test(fbLabel) || nonDocBtnRe.test(fbIconName)) continue;
                        return fb;
                    }
                    return null;
                }

                window.__yvDocQueue = window.__yvDocQueue || [];
                window.__yvDocQueueRunning = false;

                function processNextDocInQueue() {
                    if (window.__yvDocQueue.length === 0) {
                        window.__yvDocQueueRunning = false;
                        return;
                    }
                    window.__yvDocQueueRunning = true;
                    var job = window.__yvDocQueue.shift();

                    function tryClickNow() {
                        var target = (job.docIndex >= 0) ? document.querySelector('[data-yv-doc-idx="' + job.docIndex + '"]') : null;
                        if (!target && job.msgDataId) {
                            var row = document.querySelector('[data-id="' + job.msgDataId.replace(/"/g, '\\"') + '"]');
                            if (row) {
                                var canonical = row.closest('[role="row"]') || row;
                                canonical.scrollIntoView && canonical.scrollIntoView({ block: 'center' });
                                target = findDocClickTarget(canonical);
                            }
                        }
                        if (target) {
                            target.click();
                            return true;
                        }
                        return false;
                    }

                    if (tryClickNow()) {
                        setTimeout(processNextDocInQueue, 240);
                        return;
                    }

                    var root = document.querySelector('#main');
                    var scroller = root ? findChatScroller(root) : null;
                    if (scroller && job.scrollY >= 0) {
                        scroller.scrollTop = job.scrollY;
                        setTimeout(function() {
                            if (!tryClickNow()) {
                                window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onCaptureError('Document scrolled out of memory. Open it once in chat to download.');
                            }
                            setTimeout(processNextDocInQueue, 260);
                        }, 340);
                    } else {
                        window.$JS_INTERFACE_NAME && window.$JS_INTERFACE_NAME.onCaptureError('Document moved out of view. Scroll to it in chat and try again.');
                        setTimeout(processNextDocInQueue, 200);
                    }
                }

                window.__yvTriggerDocDownload = function(docIndex, msgDataId, scrollY) {
                    window.__yvDocQueue.push({
                        docIndex: docIndex,
                        msgDataId: msgDataId || '',
                        scrollY: typeof scrollY === 'number' ? scrollY : -1
                    });
                    if (!window.__yvDocQueueRunning) {
                        processNextDocInQueue();
                    }
                };

                function scanVisibleChatItems(root, currentScrollY) {
                    var oldDocs = document.querySelectorAll('[data-yv-doc-idx]');
                    for (var d = 0; d < oldDocs.length; d++) {
                        oldDocs[d].removeAttribute('data-yv-doc-idx');
                    }

                    var seenUrls = {};
                    var seenDocNodes = [];
                    var seenDocRows = [];
                    var items = [];
                    var docCounter = 0;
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
                        var idx = docCounter++;
                        clickTarget.setAttribute('data-yv-doc-idx', String(idx));
                        var docTitle = extractDocTitleFromRow(canonicalRow) || ('Document_' + (idx + 1));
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
                            subtitle: compactSub || 'Tap Send to download & bridge document',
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
                        setTimeout(function() {
                            absorb(scanVisibleChatItems(root, scroller.scrollTop));
                            stepScrollUp();
                        }, 260);
                    }
                    stepScrollUp();
                }

                window.__yvCollectChatItems = function(append) {
                    sweepChatHistory(append ? 3 : 2, !!append, !append);
                };

                window.__yvScanActiveChatMedia = window.__yvCollectChatItems;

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
                            height: 100% !important;
                            min-height: 100% !important;
                            max-height: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            overflow: hidden !important;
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
                        html.yv-mobile-fit #app > div > div,
                        html.yv-mobile-fit .app-wrapper-web,
                        html.yv-mobile-fit .two {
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
                        /* Chat List Screen (looks like WhatsApp mobile home tab) */
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-shell="1"] {
                            display: flex !important;
                            flex-direction: column !important;
                            width: 100vw !important;
                            height: 100% !important;
                            min-height: 100% !important;
                            max-height: 100% !important;
                            overflow: hidden !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="side"] {
                            order: 1 !important;
                            position: relative !important;
                            left: auto !important;
                            flex: 1 1 0% !important;
                            width: 100vw !important;
                            min-width: 100vw !important;
                            max-width: 100vw !important;
                            height: 0 !important;
                            min-height: 0 !important;
                            max-height: 100% !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 1 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] {
                            order: 2 !important;
                            position: relative !important;
                            left: auto !important;
                            flex: 0 0 48px !important;
                            width: 100% !important;
                            min-width: 0 !important;
                            max-width: 100vw !important;
                            height: 48px !important;
                            min-height: 48px !important;
                            max-height: 48px !important;
                            display: flex !important;
                            flex-direction: row !important;
                            flex-wrap: nowrap !important;
                            align-items: center !important;
                            justify-content: space-between !important;
                            padding: 0 8px !important;
                            margin: 0 !important;
                            box-sizing: border-box !important;
                            border: none !important;
                            border-top: 1px solid rgba(128, 128, 128, 0.18) !important;
                            overflow: hidden !important;
                            visibility: visible !important;
                            pointer-events: auto !important;
                            z-index: 2 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] div,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] span {
                            flex-direction: row !important;
                            align-items: center !important;
                            height: auto !important;
                            min-height: 0 !important;
                            max-height: 44px !important;
                            width: auto !important;
                            min-width: 0 !important;
                            max-width: 100% !important;
                            margin-top: 0 !important;
                            margin-bottom: 0 !important;
                            border: none !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] > div {
                            width: 100% !important;
                            justify-content: space-between !important;
                            margin: 0 !important;
                            padding: 0 !important;
                            gap: 0 !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] > div > div {
                            margin: 0 !important;
                            padding: 0 !important;
                            gap: 2px !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] hr {
                            display: none !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] button,
                        html.yv-mobile-fit[data-yv-pane="chats"] [data-yv-role="nav"] [role="button"] {
                            flex: 0 0 auto !important;
                            width: 34px !important;
                            min-width: 34px !important;
                            max-width: 34px !important;
                            height: 34px !important;
                            min-height: 34px !important;
                            max-height: 34px !important;
                            margin: 0 !important;
                            padding: 2px !important;
                            display: flex !important;
                            align-items: center !important;
                            justify-content: center !important;
                            box-sizing: border-box !important;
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
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="application"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-testid="conversation-panel-messages"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] > div,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-id] {
                            max-width: 100% !important;
                            min-width: 0 !important;
                            box-sizing: border-box !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [data-testid="msg-container"],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .message-in,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .message-out {
                            max-width: calc(100vw - 44px) !important;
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
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > header,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main > footer,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] > div {
                            padding-left: 8px !important;
                            padding-right: 8px !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .copyable-text,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main .selectable-text,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] [title],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] span,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] a,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] p,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] pre,
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] code {
                            min-width: 0 !important;
                            max-width: 100% !important;
                            white-space: normal !important;
                            overflow-wrap: anywhere !important;
                            word-break: break-word !important;
                        }
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] [data-icon],
                        html.yv-mobile-fit[data-yv-pane="chat"] #main [role="row"] svg {
                            flex-shrink: 0 !important;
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

                            var children = shell.children;
                            var bestNav = null;
                            var bestNavScore = 0;
                            for (var k = 0; k < children.length; k++) {
                                var cand = children[k];
                                if (cand === sideCol || cand === mainCol) continue;
                                if (cand.querySelector && cand.querySelector('#main')) continue;
                                var btnCount = cand.querySelectorAll ? cand.querySelectorAll('button, [role="button"], [role="tab"]').length : 0;
                                var hasHeader = cand.tagName === 'HEADER' || (cand.querySelector && !!cand.querySelector('header'));
                                var score = (cand.tagName === 'HEADER' ? 100 : (hasHeader ? 50 : 0)) + btnCount;
                                if ((hasHeader || btnCount >= 3) && score > bestNavScore) {
                                    bestNav = cand;
                                    bestNavScore = score;
                                }
                            }
                            for (var m = 0; m < children.length; m++) {
                                var child = children[m];
                                if (child === sideCol || child === mainCol) continue;
                                setRoleAttr(child, child === bestNav ? 'nav' : 'splash');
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

                // Long-press on any message/media/doc inside #main opens multi-select picker
                var __yvLongPressTimer = null;
                var __yvTouchStartX = 0;
                var __yvTouchStartY = 0;
                document.addEventListener('touchstart', function(ev) {
                    if (__yvLongPressTimer) clearTimeout(__yvLongPressTimer);
                    if (!ev.touches || ev.touches.length !== 1) return;
                    var msg = ev.target && ev.target.closest ? ev.target.closest('#main [data-id], #main [role="row"]') : null;
                    if (!msg) return;
                    __yvTouchStartX = ev.touches[0].clientX;
                    __yvTouchStartY = ev.touches[0].clientY;
                    __yvLongPressTimer = setTimeout(function() {
                        __yvLongPressTimer = null;
                        window.__yvCollectChatItems && window.__yvCollectChatItems();
                    }, 520);
                }, true);
                document.addEventListener('touchmove', function(ev) {
                    if (!__yvLongPressTimer || !ev.touches || ev.touches.length !== 1) return;
                    var dx = Math.abs(ev.touches[0].clientX - __yvTouchStartX);
                    var dy = Math.abs(ev.touches[0].clientY - __yvTouchStartY);
                    if (dx > 12 || dy > 12) {
                        clearTimeout(__yvLongPressTimer);
                        __yvLongPressTimer = null;
                    }
                }, true);
                document.addEventListener('touchend', function() {
                    if (__yvLongPressTimer) {
                        clearTimeout(__yvLongPressTimer);
                        __yvLongPressTimer = null;
                    }
                }, true);
                document.addEventListener('touchcancel', function() {
                    if (__yvLongPressTimer) {
                        clearTimeout(__yvLongPressTimer);
                        __yvLongPressTimer = null;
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
