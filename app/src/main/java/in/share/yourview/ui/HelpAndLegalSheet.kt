package `in`.share.yourview.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.share.yourview.BuildConfig
import `in`.share.yourview.R
import `in`.share.yourview.ui.theme.JetBrainsMonoFontFamily
import `in`.share.yourview.ui.theme.YvTheme

enum class LegalTab {
    HELP,
    PRIVACY,
    TERMS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpAndLegalSheet(
    initialTab: LegalTab,
    isDarkTheme: Boolean,
    onToggleDarkMode: () -> Unit,
    onOpenPlayStore: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = YvTheme.colors
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    val supportEmail = stringResource(R.string.support_email)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                        text = stringResource(R.string.legal_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Share2YV v${BuildConfig.VERSION_NAME} · $supportEmail",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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

            // Segmented Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LegalTabChip(
                    label = stringResource(R.string.legal_tab_help),
                    selected = selectedTab == LegalTab.HELP,
                    onClick = { selectedTab = LegalTab.HELP },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("legal_tab_help")
                )
                LegalTabChip(
                    label = stringResource(R.string.legal_tab_privacy),
                    selected = selectedTab == LegalTab.PRIVACY,
                    onClick = { selectedTab = LegalTab.PRIVACY },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("legal_tab_privacy")
                )
                LegalTabChip(
                    label = stringResource(R.string.legal_tab_terms),
                    selected = selectedTab == LegalTab.TERMS,
                    onClick = { selectedTab = LegalTab.TERMS },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("legal_tab_terms")
                )
            }

            HorizontalDivider(color = colors.border)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (selectedTab) {
                    LegalTab.HELP -> {
                        // Theme Switch inside Help & Preferences
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.softAccent,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (isDarkTheme) Icons.Default.DarkMode else Icons.Default.LightMode,
                                    contentDescription = null,
                                    tint = colors.primaryDark
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isDarkTheme) "Dark Mode Active" else "Light Mode Active",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.primaryDark
                                    )
                                    Text(
                                        text = "Switch between Dark and Light appearance across Share2YV",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.muted
                                    )
                                }
                                Switch(
                                    checked = isDarkTheme,
                                    onCheckedChange = { onToggleDarkMode() },
                                    modifier = Modifier.testTag("legal_theme_switch"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = colors.onPrimary,
                                        checkedTrackColor = colors.primary
                                    )
                                )
                            }
                        }

                        LegalSectionCard(
                            title = "1. Pair With Desktop (yourview.in/share/)",
                            body = "Open https://yourview.in/share/ on your computer to view your 6-character PIN or QR code. Enter the PIN manually or tap Scan QR in Share2YV. Once paired, live heartbeat checks verify your desktop connection automatically."
                        )
                        LegalSectionCard(
                            title = "2. Send Photos, Files & Shared Items",
                            body = "Use Pick Photos & Videos for Android's zero-permission Photo Picker, Pick Any Files for PDFs/Office/ZIP archives, or share directly from Gallery and other apps to Share2YV. Enable Zero-Tap Instant Send to queue uploads immediately without extra confirmation sheets."
                        )
                        LegalSectionCard(
                            title = "3. Multi-Account WhatsApp Web Workspace",
                            body = "Link up to 3 independent WhatsApp Web sessions inside the WhatsApp Web tab. Use the Select button inside any chat to batch-capture documents, media, or chat text—and optionally bundle multiple items as a single ZIP—before sending to your paired desktop."
                        )
                        LegalSectionCard(
                            title = "4. Contact & Support",
                            body = "Need help with pairing, uploads, or account data? Reach our support team directly at $supportEmail."
                        )

                        Button(
                            onClick = { launchEmailSupport(context, supportEmail) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("email_support_button"),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Email,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.legal_email_support_btn),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Support Email", supportEmail))
                                    Toast.makeText(context, "Copied $supportEmail", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("copy_support_email_button"),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.border)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    tint = colors.primaryDark,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.legal_copy_email_btn), color = colors.ink)
                            }

                            OutlinedButton(
                                onClick = onOpenPlayStore,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.border)
                            ) {
                                Text(
                                    text = "Google Play",
                                    color = colors.primaryDark,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    LegalTab.PRIVACY -> {
                        LegalSectionCard(
                            title = "Effective Overview",
                            body = "Share2YV is built with a privacy-first local architecture. We collect no advertising identifiers, run no behavioral analytics SDKs, and display no ads. Support and privacy inquiries: $supportEmail."
                        )
                        LegalSectionCard(
                            title = "1. Files, Media & Clipboard Transfers",
                            body = "Files, photos, videos, and clipboard text notes that you explicitly select or share to Share2YV are copied temporarily into app-private cache (staged_uploads / wa_blobs) and uploaded over HTTPS exclusively to https://yourview.in/share/upload.php for the 6-character Desktop PIN you paired. Temporary cached upload files are deleted after successful transfer or purged automatically after 24 hours."
                        )
                        LegalSectionCard(
                            title = "2. Local Encrypted Storage (On-Device Only)",
                            body = "Your active Desktop PIN, recent 3 PINs, theme preference, and multi-account WhatsApp Web session cookies/localStorage snapshots are stored solely on your device in private app storage encrypted with Android Keystore AES-256-GCM. Sensitive PIN vaults, transfer databases, and session caches are excluded from Android cloud backups."
                        )
                        LegalSectionCard(
                            title = "3. Permissions & How Each Is Used",
                            body = "• Zero Storage Permission for Media: Photo/video picking uses Android's Photo Picker and Storage Access Framework (never READ_EXTERNAL_STORAGE or READ_MEDIA_*).\n" +
                                "• Camera (Optional, Runtime): Used strictly on-device with ML Kit to scan desktop pairing QR codes (frames never leave your device), or when you grant camera access inside WhatsApp Web.\n" +
                                "• Microphone (Optional, Runtime): Used strictly when you record voice notes or place calls inside WhatsApp Web.\n" +
                                "• Notifications & Data-Sync Service: Used only to show active background file upload progress."
                        )
                        LegalSectionCard(
                            title = "4. Third-Party Web Content & Deletion",
                            body = "The WhatsApp Web tab loads https://web.whatsapp.com inside an isolated Android WebView and is governed by WhatsApp/Meta's own privacy practices. You can delete transfer records, tap Unpair to erase your active PIN, or log out of any WhatsApp session to wipe cached session data immediately. Contact $supportEmail for data assistance."
                        )
                    }

                    LegalTab.TERMS -> {
                        LegalSectionCard(
                            title = "1. Acceptance & Independent Utility Notice",
                            body = "By using Share2YV, you agree to these Terms of Service. Share2YV is an independent file-bridge utility for https://yourview.in/share/ and is not affiliated with, sponsored by, or endorsed by WhatsApp LLC or Meta Platforms, Inc."
                        )
                        LegalSectionCard(
                            title = "2. User Responsibilities & Desktop PINs",
                            body = "You are solely responsible for keeping your 6-character Desktop PIN private and verifying that you have authorization to upload, share, or transmit every document, image, video, or note sent through Share2YV. Do not use Share2YV to distribute malware, unlawful files, or content violating third-party intellectual property."
                        )
                        LegalSectionCard(
                            title = "3. Third-Party Services & Embedded WebView",
                            body = "Use of WhatsApp Web inside the workspace tab remains subject to WhatsApp's official Terms of Service and privacy policies. External links tapped inside chats open in your device's system browser."
                        )
                        LegalSectionCard(
                            title = "4. Updates, Availability & Liability",
                            body = "Official Share2YV updates are distributed through Google Play. Desktop transfer availability depends on your network connection and yourview.in/share/ service status. To the extent permitted by law, Share2YV is provided on an 'as is' basis without warranties of uninterrupted availability."
                        )
                        LegalSectionCard(
                            title = "5. Governing Contact & Support",
                            body = "For legal notices, takedown inquiries, bug reports, or customer support, email $supportEmail."
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegalTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = YvTheme.colors
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.primary else colors.background,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.border)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (selected) colors.onPrimary else colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LegalSectionCard(
    title: String,
    body: String
) {
    val colors = YvTheme.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colors.background,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.ink
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
        }
    }
}

private fun launchEmailSupport(context: Context, email: String) {
    val uri = Uri.parse(
        "mailto:$email?subject=" + Uri.encode("Share2YV Support (v${BuildConfig.VERSION_NAME})")
    )
    val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching {
        context.startActivity(intent)
    }.onFailure {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Support Email", email))
        Toast.makeText(
            context,
            "No email app found. Copied $email to clipboard.",
            Toast.LENGTH_LONG
        ).show()
    }
}
