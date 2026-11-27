package `in`.share.yourview.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.share.yourview.R
import `in`.share.yourview.StagedShareBatch
import `in`.share.yourview.data.PinParser
import `in`.share.yourview.data.ShareStagingHelper
import `in`.share.yourview.ui.theme.JetBrainsMonoFontFamily
import `in`.share.yourview.ui.theme.YvBorder
import `in`.share.yourview.ui.theme.YvInk
import `in`.share.yourview.ui.theme.YvMuted
import `in`.share.yourview.ui.theme.YvPrimary
import `in`.share.yourview.ui.theme.YvPrimaryDark
import `in`.share.yourview.ui.theme.YvSoftAccent
import `in`.share.yourview.ui.theme.YvSurface
import `in`.share.yourview.webview.ChatSelectableItem
import `in`.share.yourview.webview.WhatsAppBlobCapture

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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val totalBytes = batch.items.sumOf { it.sizeBytes }
    val hasValidPin = PinParser.isValidPin(activePin)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = YvSurface,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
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
                        .size(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.review_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = YvInk
                    )
                    Text(
                        text = "${batch.items.size} item(s) · ${ShareStagingHelper.formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = YvMuted
                    )
                }
            }

            HorizontalDivider(color = YvBorder)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(batch.items, key = { it.id }) { item ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, YvBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = null,
                                tint = YvPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = YvInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.previewSnippet?.let { "\"$it\"" }
                                        ?: "${ShareStagingHelper.formatBytes(item.sizeBytes)} · ${item.mimeType}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = YvMuted,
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
                                    tint = YvMuted
                                )
                            }
                        }
                    }
                }
            }

            if (batch.items.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = YvSoftAccent,
                    border = BorderStroke(1.dp, YvPrimary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderZip,
                            contentDescription = null,
                            tint = YvPrimaryDark
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.review_bundle_zip_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = YvPrimaryDark
                            )
                            Text(
                                text = stringResource(R.string.review_bundle_zip_subtitle, batch.items.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = YvMuted
                            )
                        }
                        Switch(
                            checked = batch.bundleAsZip,
                            onCheckedChange = onToggleBundleZip,
                            modifier = Modifier.testTag("bundle_zip_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = YvPrimary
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
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, YvBorder)
                ) {
                    Text(stringResource(R.string.review_cancel_btn), color = YvInk)
                }

                Button(
                    onClick = if (hasValidPin) onConfirmSend else onPairPinFirst,
                    enabled = !isBundlingZip,
                    modifier = Modifier
                        .weight(1.7f)
                        .height(48.dp)
                        .testTag("review_confirm_send_button"),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasValidPin = PinParser.isValidPin(activePin)
    val totalBytes = captures.sumOf { it.sizeBytes }

    ModalBottomSheet(
        onDismissRequest = onAddMore,
        sheetState = sheetState,
        containerColor = YvSurface,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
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
                        .clip(RoundedCornerShape(6.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasValidPin) {
                            stringResource(R.string.wa_bridge_title, activePin)
                        } else {
                            stringResource(R.string.wa_bridge_unpaired_title)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = YvInk
                    )
                    Text(
                        text = "${captures.size} captured file(s) · ${ShareStagingHelper.formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = YvMuted
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(captures, key = { it.id }) { capture ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, YvBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.UploadFile,
                                contentDescription = null,
                                tint = YvPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = capture.fileName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = YvInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Acct ${capture.accountIndex} · ${ShareStagingHelper.formatBytes(capture.sizeBytes)} · ${capture.mimeType}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = YvMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onRemoveItem(capture.id) },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove ${capture.fileName}",
                                    tint = YvMuted
                                )
                            }
                        }
                    }
                }
            }

            if (captures.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = YvSoftAccent,
                    border = BorderStroke(1.dp, YvPrimary.copy(alpha = 0.25f))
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
                            tint = YvPrimaryDark
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.review_bundle_zip_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = YvPrimaryDark
                            )
                            Text(
                                text = stringResource(R.string.review_bundle_zip_subtitle, captures.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = YvMuted
                            )
                        }
                        Switch(
                            checked = bundleAsZip,
                            onCheckedChange = onToggleBundleZip,
                            modifier = Modifier.testTag("wa_bundle_zip_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = YvPrimary
                            )
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, YvBorder)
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
                        color = YvInk,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = autoSendEnabled,
                        onCheckedChange = onToggleAutoSend,
                        modifier = Modifier.testTag("wa_auto_send_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = YvPrimary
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
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, YvBorder)
                ) {
                    Text(stringResource(R.string.wa_bridge_save_skip), color = YvInk)
                }

                OutlinedButton(
                    onClick = onAddMore,
                    modifier = Modifier
                        .weight(1.1f)
                        .height(48.dp)
                        .testTag("wa_bridge_add_more_button"),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, YvPrimary)
                ) {
                    Text(stringResource(R.string.wa_bridge_add_more), color = YvPrimaryDark)
                }

                Button(
                    onClick = onConfirmSend,
                    enabled = hasValidPin && !isBundlingZip,
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp)
                        .testTag("wa_bridge_upload_button"),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasValidPin = PinParser.isValidPin(activePin)
    var selectedIds by remember {
        mutableStateOf(if (items.size == 1) setOf(items.first().id) else emptySet())
    }
    var bundleAsZip by remember { mutableStateOf(false) }

    val selectedItems = items.filter { it.id in selectedIds }
    val allSelected = selectedIds.size == items.size && items.isNotEmpty()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = YvSurface,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yv_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.wa_select_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = YvInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${selectedItems.size} of ${items.size} loaded · pick any",
                        style = MaterialTheme.typography.bodySmall,
                        color = YvMuted
                    )
                }
                TextButton(
                    onClick = onScanOlder,
                    modifier = Modifier.testTag("wa_scan_older_button")
                ) {
                    Text(
                        text = "+ Older",
                        color = YvPrimaryDark
                    )
                }
                TextButton(
                    onClick = {
                        selectedIds = if (allSelected) emptySet() else items.map { it.id }.toSet()
                    },
                    modifier = Modifier.testTag("wa_select_all_toggle")
                ) {
                    Text(
                        text = if (allSelected) "Clear" else "Select All",
                        color = YvPrimary
                    )
                }
            }

            HorizontalDivider(color = YvBorder)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    val isChecked = item.id in selectedIds
                    val thumbBitmap = remember(item.thumbnailBase64) {
                        val raw = item.thumbnailBase64?.substringAfter(',', item.thumbnailBase64)
                        if (raw.isNullOrBlank()) null
                        else runCatching {
                            val bytes = Base64.decode(raw, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }.getOrNull()
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                selectedIds = if (isChecked) selectedIds - item.id else selectedIds + item.id
                            },
                        shape = RoundedCornerShape(6.dp),
                        color = if (isChecked) YvSoftAccent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, if (isChecked) YvPrimary else YvBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    selectedIds = if (checked) selectedIds + item.id else selectedIds - item.id
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = YvPrimary,
                                    uncheckedColor = YvMuted
                                )
                            )

                            if (thumbBitmap != null) {
                                Image(
                                    bitmap = thumbBitmap,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                            } else {
                                val icon = when (item.kind) {
                                    "image" -> Icons.Default.Image
                                    "video" -> Icons.Default.Movie
                                    "audio" -> Icons.Default.Audiotrack
                                    "text" -> Icons.Default.TextFields
                                    else -> Icons.Default.Description
                                }
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = YvPrimaryDark,
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = YvInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.subtitle.isNotBlank()) {
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = YvMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (selectedItems.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = YvSoftAccent,
                    border = BorderStroke(1.dp, YvPrimary.copy(alpha = 0.25f))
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
                            tint = YvPrimaryDark
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.review_bundle_zip_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = YvPrimaryDark
                            )
                            Text(
                                text = stringResource(R.string.review_bundle_zip_subtitle, selectedItems.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = YvMuted
                            )
                        }
                        Switch(
                            checked = bundleAsZip,
                            onCheckedChange = { bundleAsZip = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = YvPrimary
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
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, YvBorder)
                ) {
                    Text(stringResource(R.string.review_cancel_btn), color = YvInk)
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
                        .weight(1.7f)
                        .height(48.dp)
                        .testTag("wa_select_send_button"),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
                ) {
                    Text(
                        text = if (hasValidPin) {
                            "Send (${selectedItems.size}) to $activePin"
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
