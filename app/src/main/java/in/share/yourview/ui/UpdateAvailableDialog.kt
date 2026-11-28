package `in`.share.yourview.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `in`.share.yourview.BuildConfig
import `in`.share.yourview.R
import `in`.share.yourview.network.AppUpdateInfo
import `in`.share.yourview.ui.theme.JetBrainsMonoFontFamily
import `in`.share.yourview.ui.theme.YvBorder
import `in`.share.yourview.ui.theme.YvInk
import `in`.share.yourview.ui.theme.YvMuted
import `in`.share.yourview.ui.theme.YvPrimary
import `in`.share.yourview.ui.theme.YvPrimaryDark
import `in`.share.yourview.ui.theme.YvSoftAccent
import `in`.share.yourview.ui.theme.YvSurface
import kotlin.math.roundToInt

@Composable
fun UpdateAvailableDialog(
    updateInfo: AppUpdateInfo,
    isDownloading: Boolean = false,
    downloadProgress: Float? = null,
    onUpdateNow: (AppUpdateInfo) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (!updateInfo.mandatory && !isDownloading) onDismiss()
        },
        containerColor = YvSurface,
        shape = RoundedCornerShape(10.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yv_logo),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Text(
                    text = stringResource(R.string.update_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = YvInk
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = YvSoftAccent,
                    border = BorderStroke(1.dp, YvPrimary.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = stringResource(
                            R.string.update_version_transition,
                            BuildConfig.VERSION_NAME,
                            updateInfo.versionName
                        ),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = YvPrimaryDark,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                Text(
                    text = updateInfo.releaseNotes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = YvMuted
                )

                if (isDownloading) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val pctText = downloadProgress?.let {
                            "Downloading update… ${(it * 100f).roundToInt()}%"
                        } ?: "Downloading update package…"
                        Text(
                            text = pctText,
                            style = MaterialTheme.typography.labelMedium,
                            color = YvPrimaryDark
                        )
                        if (downloadProgress != null) {
                            LinearProgressIndicator(
                                progress = { downloadProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = YvPrimary,
                                trackColor = YvSoftAccent
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = YvPrimary,
                                trackColor = YvSoftAccent
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onUpdateNow(updateInfo) },
                enabled = !isDownloading,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("update_now_button"),
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = YvPrimary)
            ) {
                if (isDownloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Downloading…")
                } else {
                    Text(stringResource(R.string.update_now_btn))
                }
            }
        },
        dismissButton = if (!updateInfo.mandatory && !isDownloading) {
            {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("update_later_button"),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, YvBorder)
                ) {
                    Text(stringResource(R.string.update_later_btn), color = YvInk)
                }
            }
        } else {
            null
        }
    )
}
