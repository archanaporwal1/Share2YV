package `in`.share.yourview.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.share.yourview.R
import `in`.share.yourview.StagedShareBatch
import `in`.share.yourview.data.PinParser
import `in`.share.yourview.data.ShareStagingHelper
import java.io.File
import `in`.share.yourview.ui.theme.JetBrainsMonoFontFamily
import `in`.share.yourview.ui.theme.YvSemanticColors
import `in`.share.yourview.ui.theme.YvTheme
import `in`.share.yourview.webview.ChatSelectableItem
import `in`.share.yourview.webview.WhatsAppBlobCapture
import java.util.Locale

private enum class SelectFilter(val label: String) {
    ALL("All"),
    DOCS("Docs"),
    MEDIA("Media"),
    TEXT("Text")
}

private data class FileBadgeStyle(
    val label: String,
    val bgColor: Color,
    val fgColor: Color
)

private fun resolveDocumentBadgeStyle(
    fileName: String,
    mimeType: String = "",
    kind: String = "",
    colors: YvSemanticColors
): FileBadgeStyle {
    val ext = fileName.substringAfterLast('.', "").uppercase(Locale.US).take(5)
    val mime = mimeType.lowercase(Locale.US)
    return when {
        ext == "PDF" || mime.contains("pdf") ->
            FileBadgeStyle("PDF", colors.errorBg, colors.errorInk)
        ext in listOf("DOC", "DOCX", "RTF", "ODT") || mime.contains("word") ->
            FileBadgeStyle(
                ext.ifBlank { "DOC" },
                if (colors.isDark) Color(0xFF1A2942) else Color(0xFFE5EEFA),
                if (colors.isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
            )
        ext in listOf("XLS", "XLSX", "CSV", "ODS") || mime.contains("sheet") || mime.contains("excel") || mime.contains("csv") ->
            FileBadgeStyle(ext.ifBlank { "XLS" }, colors.softAccent, colors.primaryDark)
        ext in listOf("PPT", "PPTX", "ODP") || mime.contains("presentation") ->
            FileBadgeStyle(ext.ifBlank { "PPT" }, colors.warningBg, colors.warningInk)
        ext in listOf("ZIP", "RAR", "7Z", "TAR", "GZ") || mime.contains("zip") || mime.contains("archive") ->
            FileBadgeStyle(
                ext.ifBlank { "ZIP" },
                if (colors.isDark) Color(0xFF34241B) else Color(0xFFF3ECE7),
                if (colors.isDark) Color(0xFFE7B992) else Color(0xFF6B4226)
            )
        ext in listOf("TXT", "MD", "JSON", "XML", "LOG") || kind == "text" || mime.startsWith("text/") ->
            FileBadgeStyle(ext.ifBlank { "TXT" }, colors.surfaceVariant, colors.ink)
        kind == "image" || mime.startsWith("image/") ->
            FileBadgeStyle(ext.ifBlank { "IMG" }, colors.softAccent, colors.primaryDark)
        kind == "video" || mime.startsWith("video/") ->
            FileBadgeStyle(
                ext.ifBlank { "VID" },
                if (colors.isDark) Color(0xFF2B2142) else Color(0xFFEDE9FE),
                if (colors.isDark) Color(0xFFC4B5FD) else Color(0xFF5B21B6)
            )
        kind == "audio" || mime.startsWith("audio/") ->
            FileBadgeStyle(ext.ifBlank { "AUD" }, colors.warningBg, colors.warningInk)
        ext.isNotBlank() ->
            FileBadgeStyle(ext, colors.softAccent, colors.primaryDark)
        else ->
            FileBadgeStyle("FILE", colors.softAccent, colors.primaryDark)
    }
}

@Composable
private fun FileTypeBadgeTile(
    fileName: String,
    mimeType: String = "",
    kind: String = "",
    thumbnailBitmap: ImageBitmap? = null
) {
    val colors = YvTheme.colors
    if (thumbnailBitmap != null) {
        Image(
            bitmap = thumbnailBitmap,
            contentDescription = fileName,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
        )
        return
    }

    val badge = remember(fileName, mimeType, kind, colors) {
        resolveDocumentBadgeStyle(fileName, mimeType, kind, colors)
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(badge.bgColor)
            .border(1.dp, badge.fgColor.copy(alpha = 0.16f), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        when (kind) {
            "image" -> Icon(
                imageVector = Icons.Default.Image,
                contentDescription = null,
                tint = badge.fgColor,
                modifier = Modifier.size(22.dp)
            )
            "video" -> Icon(
                imageVector = Icons.Default.Movie,
                contentDescription = null,
                tint = badge.fgColor,
                modifier = Modifier.size(22.dp)
            )
            "audio" -> Icon(
                imageVector = Icons.Default.Audiotrack,
                contentDescription = null,
                tint = badge.fgColor,
                modifier = Modifier.size(22.dp)
            )
            "text" -> Icon(
                imageVector = Icons.Default.TextFields,
                contentDescription = null,
                tint = badge.fgColor,
                modifier = Modifier.size(20.dp)
            )
            else -> {
                if (badge.label.length <= 4) {
                    Text(
                        text = badge.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        ),
                        color = badge.fgColor,
                        maxLines = 1
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = badge.fgColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionCircleBadge(selected: Boolean) {
    val colors = YvTheme.colors
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (selected) colors.primary else colors.surface)
            .border(
                width = if (selected) 0.dp else 1.5.dp,
                color = if (selected) colors.primary else colors.border,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected",
                tint = colors.onPrimary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareReviewBottomSheet(
    batch: StagedShareBatch,
    activePin: String,
    isBundlingZip: Boolean,
    onToggleBundleZip: (Boolean) -> Unit,
    onRemoveItem: (String) -> Unit,
    onConfirmSend: () -> Unit,
    onPairPinFirst: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = YvTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val totalBytes = batch.items.sumOf { it.sizeBytes }
    val hasValidPin = PinParser.isValidPin(activePin)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yv_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.review_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.ink
                    )
                    Text(
                        text = "${batch.items.size} item(s) · ${ShareStagingHelper.formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                }
            }

            HorizontalDivider(color = colors.border)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(batch.items, key = { it.id }) { item ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.background,
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FileTypeBadgeTile(
                                fileName = item.displayName,
                                mimeType = item.mimeType
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.previewSnippet?.let { "\"$it\"" }
                                        ?: ShareStagingHelper.formatBytes(item.sizeBytes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.muted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onRemoveItem(item.id) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove ${item.displayName}",
                                    tint = colors.muted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (batch.items.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.softAccent,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderZip,
                            contentDescription = null,
                            tint = colors.primaryDark
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.review_bundle_zip_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.primaryDark
                            )
                            Text(
                                text = stringResource(R.string.review_bundle_zip_subtitle, batch.items.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.muted
                            )
                        }
                        Switch(
                            checked = batch.bundleAsZip,
                            onCheckedChange = onToggleBundleZip,
                            modifier = Modifier.testTag("bundle_zip_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = colors.primary
                            )
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("review_cancel_button"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Text(stringResource(R.string.review_cancel_btn), color = colors.ink)
                }

                Button(
                    onClick = if (hasValidPin) onConfirmSend else onPairPinFirst,
                    enabled = !isBundlingZip,
                    modifier = Modifier
                        .weight(1.7f)
                        .height(48.dp)
                        .testTag("review_confirm_send_button"),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                ) {
                    if (isBundlingZip) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text(
                            text = if (hasValidPin) {
                                stringResource(R.string.review_send_now_btn, activePin)
                            } else {
                                stringResource(R.string.review_pair_first_btn)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppBlobBottomSheet(
    captures: List<WhatsAppBlobCapture>,
    activePin: String,
    bundleAsZip: Boolean,
    isBundlingZip: Boolean,
    autoSendEnabled: Boolean,
    onToggleBundleZip: (Boolean) -> Unit,
    onToggleAutoSend: (Boolean) -> Unit,
    onRemoveItem: (String) -> Unit,
    onAddMore: () -> Unit,
    onConfirmSend: () -> Unit,
    onClearAll: () -> Unit
) {
    val colors = YvTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val hasValidPin = PinParser.isValidPin(activePin)
    val totalBytes = captures.sumOf { it.sizeBytes }
    var pendingSavePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveName by rememberSaveable { mutableStateOf<String?>(null) }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val srcPath = pendingSavePath
        val fileName = pendingSaveName
        pendingSavePath = null
        pendingSaveName = null
        if (destUri != null && !srcPath.isNullOrBlank() && !fileName.isNullOrBlank()) {
            coroutineScope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val src = File(srcPath)
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            src.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("Cannot write destination file")
                    }.isSuccess
                }
                Toast.makeText(
                    context,
                    if (saved) "Saved $fileName" else "Failed to save $fileName",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onAddMore,
        sheetState = sheetState,
        containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yv_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasValidPin) {
                            stringResource(R.string.wa_bridge_title, activePin)
                        } else {
                            stringResource(R.string.wa_bridge_unpaired_title)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.ink
                    )
                    Text(
                        text = "${captures.size} file(s) ready · ${ShareStagingHelper.formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                }
            }

            HorizontalDivider(color = colors.border)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(captures, key = { it.id }) { capture ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.background,
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FileTypeBadgeTile(
                                fileName = capture.fileName,
                                mimeType = capture.mimeType
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = capture.fileName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Account ${capture.accountIndex} · ${ShareStagingHelper.formatBytes(capture.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    pendingSavePath = capture.localFilePath
                                    pendingSaveName = capture.fileName
                                    saveDocumentLauncher.launch(capture.fileName)
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Save ${capture.fileName} to device",
                                    tint = colors.primaryDark,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = { onRemoveItem(capture.id) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove ${capture.fileName}",
                                    tint = colors.muted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (captures.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.softAccent,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderZip,
                            contentDescription = null,
                            tint = colors.primaryDark
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.review_bundle_zip_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.primaryDark
                            )
                            Text(
                                text = stringResource(R.string.review_bundle_zip_subtitle, captures.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.muted
                            )
                        }
                        Switch(
                            checked = bundleAsZip,
                            onCheckedChange = onToggleBundleZip,
                            modifier = Modifier.testTag("wa_bundle_zip_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = colors.primary
                            )
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.background,
                border = BorderStroke(1.dp, colors.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.wa_bridge_auto_send),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.ink,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = autoSendEnabled,
                        onCheckedChange = onToggleAutoSend,
                        modifier = Modifier.testTag("wa_auto_send_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.primary
                        )
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onClearAll,
                    modifier = Modifier
                        .weight(0.9f)
                        .height(48.dp)
                        .testTag("wa_bridge_clear_button"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Text(stringResource(R.string.wa_bridge_save_skip), color = colors.ink)
                }

                OutlinedButton(
                    onClick = onAddMore,
                    modifier = Modifier
                        .weight(1.1f)
                        .height(48.dp)
                        .testTag("wa_bridge_add_more_button"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.primary)
                ) {
                    Text(stringResource(R.string.wa_bridge_add_more), color = colors.primaryDark)
                }

                Button(
                    onClick = onConfirmSend,
                    enabled = hasValidPin && !isBundlingZip,
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("wa_bridge_upload_button"),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                ) {
                    if (isBundlingZip) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text(
                            text = if (captures.size > 1) {
                                "Send (${captures.size})"
                            } else {
                                stringResource(R.string.wa_bridge_send_btn)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppChatSelectSheet(
    items: List<ChatSelectableItem>,
    activePin: String,
    onPairPinFirst: () -> Unit,
    onScanOlder: () -> Unit = {},
    onConfirmSelected: (selected: List<ChatSelectableItem>, bundleAsZip: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = YvTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasValidPin = PinParser.isValidPin(activePin)
    var selectedIds by remember {
        mutableStateOf(if (items.size == 1) setOf(items.first().id) else emptySet())
    }
    var bundleAsZip by remember { mutableStateOf(false) }
    var activeFilter by remember { mutableStateOf(SelectFilter.ALL) }

    val docCount = remember(items) { items.count { it.kind == "document" } }
    val mediaCount = remember(items) { items.count { it.kind in listOf("image", "video", "audio") } }
    val textCount = remember(items) { items.count { it.kind == "text" } }

    val filteredItems = remember(items, activeFilter) {
        when (activeFilter) {
            SelectFilter.ALL -> items
            SelectFilter.DOCS -> items.filter { it.kind == "document" }
            SelectFilter.MEDIA -> items.filter { it.kind in listOf("image", "video", "audio") }
            SelectFilter.TEXT -> items.filter { it.kind == "text" }
        }
    }

    val selectedItems = items.filter { it.id in selectedIds }
    val filteredIds = filteredItems.map { it.id }.toSet()
    val allVisibleSelected = filteredIds.isNotEmpty() && filteredIds.all { it in selectedIds }

    val filterOptions = buildList {
        add(SelectFilter.ALL to items.size)
        if (docCount > 0) add(SelectFilter.DOCS to docCount)
        if (mediaCount > 0) add(SelectFilter.MEDIA to mediaCount)
        if (textCount > 0) add(SelectFilter.TEXT to textCount)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(top = 16.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Clean Editorial Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yv_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.wa_select_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${items.size} found in chat · pick any",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (selectedItems.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = colors.softAccent,
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "${selectedItems.size} selected",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.primaryDark,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.review_cancel_btn),
                        tint = colors.muted
                    )
                }
            }

            // Category Filter Chips + Compact Action Pills
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (filterOptions.size > 2) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 4.dp)
                    ) {
                        items(filterOptions) { (filter, count) ->
                            val isSelected = activeFilter == filter
                            Surface(
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { activeFilter = filter },
                                shape = RoundedCornerShape(18.dp),
                                color = if (isSelected) colors.primary else colors.background,
                                border = BorderStroke(1.dp, if (isSelected) colors.primaryDark else colors.border)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${filter.label} ($count)",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (isSelected) Color.White else colors.ink
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onScanOlder)
                            .testTag("wa_scan_older_button"),
                        shape = RoundedCornerShape(8.dp),
                        color = colors.background,
                        border = BorderStroke(1.dp, colors.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = colors.primaryDark,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Load Older",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.primaryDark,
                                maxLines = 1
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                selectedIds = if (allVisibleSelected) {
                                    selectedIds - filteredIds
                                } else {
                                    selectedIds + filteredIds
                                }
                            }
                            .testTag("wa_select_all_toggle"),
                        shape = RoundedCornerShape(8.dp),
                        color = if (allVisibleSelected) colors.softAccent else colors.background,
                        border = BorderStroke(
                            1.dp,
                            if (allVisibleSelected) colors.primary else colors.border
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = null,
                                tint = colors.primaryDark,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (allVisibleSelected) "Clear Visible" else "Select All",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.primaryDark,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.border)

            // Clean Selectable Item Cards
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredItems, key = { it.id }) { item ->
                    val isChecked = item.id in selectedIds
                    val thumbBitmap = remember(item.thumbnailBase64) {
                        val raw = item.thumbnailBase64?.substringAfter(',', item.thumbnailBase64)
                        if (raw.isNullOrBlank()) null
                        else runCatching {
                            val bytes = Base64.decode(raw, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }.getOrNull()
                    }

                    val cleanSubtitle = remember(item.subtitle, item.kind, item.title) {
                        val raw = item.subtitle.trim()
                        when {
                            raw.equals("Tap Send to download & bridge document", ignoreCase = true) -> {
                                val ext = item.title.substringAfterLast('.', "").uppercase(Locale.US)
                                if (ext.isNotBlank() && ext.length <= 5) "$ext document" else "Document"
                            }
                            raw.isNotBlank() -> raw
                            item.kind == "image" -> "Photo"
                            item.kind == "video" -> "Video"
                            item.kind == "audio" -> "Audio clip"
                            item.kind == "text" -> "Chat message"
                            else -> "File"
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                selectedIds = if (isChecked) selectedIds - item.id else selectedIds + item.id
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isChecked) colors.softAccent.copy(alpha = 0.65f) else colors.background,
                        border = BorderStroke(
                            width = if (isChecked) 1.5.dp else 1.dp,
                            color = if (isChecked) colors.primary else colors.border
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FileTypeBadgeTile(
                                fileName = item.title,
                                kind = item.kind,
                                thumbnailBitmap = thumbBitmap
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = colors.ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = cleanSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            SelectionCircleBadge(selected = isChecked)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = selectedItems.size >= 2,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.softAccent,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderZip,
                            contentDescription = null,
                            tint = colors.primaryDark
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.review_bundle_zip_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.primaryDark
                            )
                            Text(
                                text = stringResource(R.string.review_bundle_zip_subtitle, selectedItems.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.muted
                            )
                        }
                        Switch(
                            checked = bundleAsZip,
                            onCheckedChange = { bundleAsZip = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = colors.primary
                            )
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Text(stringResource(R.string.review_cancel_btn), color = colors.ink)
                }

                Button(
                    onClick = {
                        if (hasValidPin) {
                            onConfirmSelected(selectedItems, bundleAsZip && selectedItems.size >= 2)
                        } else {
                            onPairPinFirst()
                        }
                    },
                    enabled = selectedItems.isNotEmpty() || !hasValidPin,
                    modifier = Modifier
                        .weight(1.8f)
                        .height(48.dp)
                        .testTag("wa_select_send_button"),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                ) {
                    Text(
                        text = if (hasValidPin) {
                            if (selectedItems.isEmpty()) {
                                "Select files to send"
                            } else {
                                "Send (${selectedItems.size}) to $activePin"
                            }
                        } else {
                            stringResource(R.string.wa_select_pair_btn)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
