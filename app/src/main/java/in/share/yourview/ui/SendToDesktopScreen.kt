package `in`.share.yourview.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.ContentPasteGo
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.share.yourview.BuildConfig
import `in`.share.yourview.ConnectionState
import `in`.share.yourview.R
import `in`.share.yourview.ShareUiState
import `in`.share.yourview.data.PinParser
import `in`.share.yourview.data.ShareStagingHelper
import `in`.share.yourview.data.TransferRecordEntity
import `in`.share.yourview.data.TransferStatus
import `in`.share.yourview.ui.theme.JetBrainsMonoFontFamily
import `in`.share.yourview.ui.theme.YvBackground
import `in`.share.yourview.ui.theme.YvBorder
import `in`.share.yourview.ui.theme.YvErrorBg
import `in`.share.yourview.ui.theme.YvErrorInk
import `in`.share.yourview.ui.theme.YvInk
import `in`.share.yourview.ui.theme.YvMuted
import `in`.share.yourview.ui.theme.YvPrimary
import `in`.share.yourview.ui.theme.YvPrimaryDark
import `in`.share.yourview.ui.theme.YvSoftAccent
import `in`.share.yourview.ui.theme.YvSuccessBg
import `in`.share.yourview.ui.theme.YvSuccessInk
import `in`.share.yourview.ui.theme.YvSurface
import `in`.share.yourview.ui.theme.YvWarningBg
import `in`.share.yourview.ui.theme.YvWarningInk
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SendToDesktopScreen(
    uiState: ShareUiState,
    onPinInputChanged: (String) -> Unit,
    onPairPinClicked: () -> Unit,
    onRecentPinClicked: (String) -> Unit,
    onRefreshHeartbeat: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onFilesPicked: (List<android.net.Uri>) -> Unit,
    onSendClipboardText: (String?) -> Unit,
    onToggleInstantShare: (Boolean) -> Unit,
    onRetryTransfer: (TransferRecordEntity) -> Unit,
    onDeleteTransfer: (TransferRecordEntity) -> Unit,
    onClearCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current

    val multiMediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onFilesPicked(uris)
        }
    }

    val multiDocPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onFilesPicked(uris)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(YvBackground),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Editorial Header with Embedded Golden YV Logo & Live Connection Status
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_yv_logo),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.displaySmall,
                                color = YvInk
                            )
                            Text(
                                text = stringResource(R.string.brand_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = YvMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            onClick = onCheckForUpdates,
                            enabled = !uiState.isCheckingUpdate,
                            shape = RoundedCornerShape(8.dp),
                            color = YvSurface,
                            border = BorderStroke(1.dp, YvBorder),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("check_updates_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (uiState.isCheckingUpdate) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = YvPrimary
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.SystemUpdateAlt,
                                        contentDescription = stringResource(R.string.update_check_btn_desc),
                                        tint = YvPrimaryDark,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = YvInk
                                )
                            }
                        }
                    }

                    ConnectionStatusBanner(
                        activePin = uiState.activePin,
                        connectionState = uiState.connectionState,
                        connectionMessage = uiState.connectionMessage,
                        onRefresh = onRefreshHeartbeat
                    )
                }
            }

            if (uiState.isStagingFiles) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = YvPrimary,
                        trackColor = YvSoftAccent
                    )
                }
            }

            // 2. Desktop Pairing Card (Manual PIN + QR Scanner + Recent 3 PINs)
            item {
                PairingCard(
                    pinInput = uiState.pinInput,
                    activePin = uiState.activePin,
                    recentPins = uiState.recentPins,
                    onPinInputChanged = onPinInputChanged,
                    onPairPinClicked = {
                        focusManager.clearFocus()
                        onPairPinClicked()
                    },
                    onScanQrClicked = onOpenQrScanner,
                    onRecentPinClicked = onRecentPinClicked
                )
            }

            // 3. Quick Send Tools (Multi-Media Picker + Multi-Doc Picker + Clipboard Push + Zero-Tap Mode)
            item {
                QuickSendToolsCard(
                    hasPairedPin = PinParser.isValidPin(uiState.activePin),
                    instantShareEnabled = uiState.instantShareEnabled,
                    onToggleInstantShare = onToggleInstantShare,
                    onPickMediaMulti = {
                        multiMediaPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    onPickFiles = { multiDocPicker.launch(arrayOf("*/*")) },
                    onPushClipboard = {
                        val text = clipboardManager.getText()?.text
                        onSendClipboardText(text)
                    }
                )
            }

            // 4. Transfer History Section Header
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.history_section_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = YvInk
                    )
                    if (uiState.transferHistory.any { it.status == TransferStatus.SENT }) {
                        TextButton(
                            onClick = onClearCompleted,
                            modifier = Modifier.testTag("clear_completed_button")
                        ) {
                            Text(
                                text = stringResource(R.string.history_clear_completed),
                                color = YvPrimary
                            )
                        }
                    }
                }
            }

            // 5. Empty State or Transfer History Cards
            if (uiState.transferHistory.isEmpty()) {
                item {
                    EmptyHistoryCard()
                }
            } else {
                items(uiState.transferHistory, key = { it.id }) { record ->
                    TransferHistoryRowCard(
                        record = record,
                        onRetry = { onRetryTransfer(record) },
                        onDelete = { onDeleteTransfer(record) }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ConnectionStatusBanner(
    activePin: String,
    connectionState: ConnectionState,
    connectionMessage: String?,
    onRefresh: () -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = when (connectionState) {
            ConnectionState.CONNECTED -> YvSuccessBg
            ConnectionState.CHECKING -> YvSoftAccent
            ConnectionState.UNREACHABLE -> YvWarningBg
            ConnectionState.DISCONNECTED -> YvSurface
        },
        label = "status_bg"
    )
    val borderColor = when (connectionState) {
        ConnectionState.CONNECTED -> YvPrimary.copy(alpha = 0.45f)
        ConnectionState.CHECKING -> YvPrimary.copy(alpha = 0.25f)
        ConnectionState.UNREACHABLE -> YvWarningInk.copy(alpha = 0.35f)
        ConnectionState.DISCONNECTED -> YvBorder
    }
    val dotColor = when (connectionState) {
        ConnectionState.CONNECTED -> Color(0xFF1F9D55)
        ConnectionState.CHECKING -> YvPrimary
        ConnectionState.UNREACHABLE -> YvWarningInk
        ConnectionState.DISCONNECTED -> YvMuted.copy(alpha = 0.5f)
    }

    val statusText = when (connectionState) {
        ConnectionState.CONNECTED -> "${stringResource(R.string.status_connected)} · PIN $activePin"
        ConnectionState.CHECKING -> stringResource(R.string.status_checking)
        ConnectionState.UNREACHABLE -> buildString {
            append(stringResource(R.string.status_unreachable))
            if (!connectionMessage.isNullOrBlank()) append(" ($connectionMessage)")
        }
        ConnectionState.DISCONNECTED -> stringResource(R.string.status_disconnected)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("desktop_connection_banner"),
        shape = RoundedCornerShape(6.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (connectionState == ConnectionState.CHECKING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = YvPrimary
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }

            Text(
                text = statusText,
                style = MaterialTheme.typography.labelLarge,
                color = if (connectionState == ConnectionState.UNREACHABLE) YvWarningInk else YvInk,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (PinParser.isValidPin(activePin)) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("refresh_heartbeat_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Verify connection",
                        tint = YvPrimaryDark,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PairingCard(
    pinInput: String,
    activePin: String,
    recentPins: List<String>,
    onPinInputChanged: (String) -> Unit,
    onPairPinClicked: () -> Unit,
    onScanQrClicked: () -> Unit,
    onRecentPinClicked: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = YvSurface,
        border = BorderStroke(1.dp, YvBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.pairing_section_title),
                style = MaterialTheme.typography.titleLarge,
                color = YvInk
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = onPinInputChanged,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("pin_input_field"),
                    label = { Text(stringResource(R.string.pairing_pin_label)) },
                    placeholder = { Text(stringResource(R.string.pairing_pin_hint)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 18.sp,
                        letterSpacing = 2.sp
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { onPairPinClicked() }),
                    shape = RoundedCornerShape(6.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = YvPrimary,
                        unfocusedBorderColor = YvBorder,
                        focusedLabelColor = YvPrimary
                    )
                )

                Button(
                    onClick = onPairPinClicked,
                    enabled = PinParser.isValidPin(pinInput),
                    modifier = Modifier
                        .height(54.dp)
                        .testTag("pair_pin_button"),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
                ) {
                    Text(stringResource(R.string.pairing_connect_btn))
                }
            }

            OutlinedButton(
                onClick = onScanQrClicked,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("scan_qr_button"),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, YvPrimary),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = YvSoftAccent.copy(alpha = 0.45f),
                    contentColor = YvPrimaryDark
                )
            ) {
                Icon(
                    imageVector = Icons.Default.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.pairing_scan_qr_btn))
            }

            if (recentPins.isNotEmpty()) {
                HorizontalDivider(color = YvBorder)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.pairing_recent_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = YvMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        recentPins.forEach { recent ->
                            val isActive = recent == activePin
                            Surface(
                                modifier = Modifier
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onRecentPinClicked(recent) }
                                    .testTag("recent_pin_chip_$recent"),
                                shape = RoundedCornerShape(4.dp),
                                color = if (isActive) YvSoftAccent else YvBackground,
                                border = BorderStroke(
                                    1.dp,
                                    if (isActive) YvPrimary else YvBorder
                                )
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = recent,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            letterSpacing = 1.sp
                                        ),
                                        color = if (isActive) YvPrimaryDark else YvInk
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickSendToolsCard(
    hasPairedPin: Boolean,
    instantShareEnabled: Boolean,
    onToggleInstantShare: (Boolean) -> Unit,
    onPickMediaMulti: () -> Unit,
    onPickFiles: () -> Unit,
    onPushClipboard: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = YvSurface,
        border = BorderStroke(1.dp, YvBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.quick_actions_title),
                style = MaterialTheme.typography.titleLarge,
                color = YvInk
            )

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = YvSoftAccent,
                border = BorderStroke(1.dp, YvPrimary.copy(alpha = 0.25f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.instant_mode_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = YvPrimaryDark
                        )
                        Text(
                            text = stringResource(R.string.instant_mode_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = YvMuted
                        )
                    }
                    Switch(
                        checked = instantShareEnabled,
                        onCheckedChange = onToggleInstantShare,
                        modifier = Modifier.testTag("instant_send_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = YvPrimary
                        )
                    )
                }
            }

            Button(
                onClick = onPickMediaMulti,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("pick_media_multi_button"),
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
            ) {
                Icon(
                    imageVector = Icons.Default.Collections,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.pick_media_multi_btn),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = stringResource(R.string.pick_media_multi_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedButton(
                onClick = onPickFiles,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("pick_files_button"),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, YvPrimary),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = YvSoftAccent.copy(alpha = 0.35f),
                    contentColor = YvPrimaryDark
                )
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.pick_files_btn),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = stringResource(R.string.pick_files_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = YvMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedButton(
                onClick = onPushClipboard,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("clipboard_push_button"),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, if (hasPairedPin) YvPrimary else YvBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = YvPrimaryDark)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentPasteGo,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.clipboard_push_btn),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun EmptyHistoryCard() {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = YvSurface,
        border = BorderStroke(1.dp, YvBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_yv_logo),
                contentDescription = null,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
            Text(
                text = stringResource(R.string.history_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = YvInk
            )
            Text(
                text = stringResource(R.string.history_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = YvMuted
            )
        }
    }
}

@Composable
private fun TransferHistoryRowCard(
    record: TransferRecordEntity,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val badgeBg = when (record.status) {
        TransferStatus.QUEUED, TransferStatus.UPLOADING -> YvSoftAccent
        TransferStatus.SENT -> YvSuccessBg
        TransferStatus.FAILED -> YvErrorBg
    }
    val badgeInk = when (record.status) {
        TransferStatus.QUEUED, TransferStatus.UPLOADING -> YvPrimaryDark
        TransferStatus.SENT -> YvSuccessInk
        TransferStatus.FAILED -> YvErrorInk
    }
    val badgeLabel = when (record.status) {
        TransferStatus.QUEUED -> stringResource(R.string.status_badge_queued)
        TransferStatus.UPLOADING -> stringResource(R.string.status_badge_uploading)
        TransferStatus.SENT -> stringResource(R.string.status_badge_sent)
        TransferStatus.FAILED -> stringResource(R.string.status_badge_failed)
    }

    val formattedTime = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        .format(Date(record.createdAtEpochMs))

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transfer_record_${record.id}"),
        shape = RoundedCornerShape(6.dp),
        color = YvSurface,
        border = BorderStroke(1.dp, YvBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (record.status) {
                    TransferStatus.UPLOADING -> CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = YvPrimary
                    )
                    TransferStatus.QUEUED -> Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = YvPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    TransferStatus.SENT -> Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = YvPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    TransferStatus.FAILED -> Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = YvErrorInk,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = record.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        color = YvInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${ShareStagingHelper.formatBytes(record.sizeBytes)} · PIN ${record.targetPin} · $formattedTime",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = YvMuted
                    )
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = badgeBg,
                    modifier = if (record.status == TransferStatus.FAILED) {
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onRetry)
                            .testTag("retry_transfer_${record.id}")
                    } else {
                        Modifier
                    }
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = badgeInk,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove entry",
                        tint = YvMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (record.status == TransferStatus.FAILED && !record.errorMessage.isNullOrBlank()) {
                Text(
                    text = record.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = YvErrorInk
                )
            }
        }
    }
}
