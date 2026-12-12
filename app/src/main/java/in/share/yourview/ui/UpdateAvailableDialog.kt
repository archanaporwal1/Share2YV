package `in`.share.yourview.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `in`.share.yourview.BuildConfig
import `in`.share.yourview.R
import `in`.share.yourview.network.AppUpdateInfo
import `in`.share.yourview.ui.theme.JetBrainsMonoFontFamily
import `in`.share.yourview.ui.theme.YvTheme

@Composable
fun UpdateAvailableDialog(
    updateInfo: AppUpdateInfo,
    onUpdateNow: (AppUpdateInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = YvTheme.colors
    AlertDialog(
        onDismissRequest = {
            if (!updateInfo.mandatory) onDismiss()
        },
        containerColor = colors.surface,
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
                    color = colors.ink
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.softAccent,
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f))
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
                        color = colors.primaryDark,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                Text(
                    text = updateInfo.releaseNotes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.muted
                )

                Text(
                    text = stringResource(R.string.update_browser_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onUpdateNow(updateInfo) },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("update_now_button"),
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary
                )
            ) {
                Text(stringResource(R.string.update_now_btn))
            }
        },
        dismissButton = if (!updateInfo.mandatory) {
            {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("update_later_button"),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Text(stringResource(R.string.update_later_btn), color = colors.ink)
                }
            }
        } else {
            null
        }
    )
}
