package `in`.share.yourview.network

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import `in`.share.yourview.MainActivity
import `in`.share.yourview.R

/**
 * Posts high-priority system notifications when a newer signed APK build is detected on GitHub
 * Releases, deduplicating per remote versionCode/versionName so the user is notified once per release.
 */
object UpdateNotifier {

    const val CHANNEL_ID = "share2yv_updates"
    const val NOTIFICATION_ID = 4208

    const val EXTRA_UPDATE_VERSION_CODE = "extra_update_version_code"
    const val EXTRA_UPDATE_VERSION_NAME = "extra_update_version_name"
    const val EXTRA_UPDATE_APK_URL = "extra_update_apk_url"
    const val EXTRA_UPDATE_NOTES = "extra_update_notes"
    const val EXTRA_UPDATE_MANDATORY = "extra_update_mandatory"
    const val EXTRA_AUTO_START_UPDATE = "extra_auto_start_update"

    private const val PREFS_NAME = "share2yv_update_prefs"
    private const val KEY_NOTIFIED_VERSION_CODE = "last_notified_version_code"
    private const val KEY_NOTIFIED_VERSION_NAME = "last_notified_version_name"

    fun ensureChannel(context: Context): NotificationManager? {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.update_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
        return manager
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun notifyIfNewUpdate(
        context: Context,
        update: AppUpdateInfo,
        forceNotify: Boolean = false
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        val manager = ensureChannel(context) ?: return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCode = prefs.getInt(KEY_NOTIFIED_VERSION_CODE, -1)
        val lastName = prefs.getString(KEY_NOTIFIED_VERSION_NAME, "").orEmpty()

        if (!forceNotify && lastCode == update.versionCode && lastName == update.versionName) {
            return false
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_UPDATE_VERSION_CODE, update.versionCode)
            putExtra(EXTRA_UPDATE_VERSION_NAME, update.versionName)
            putExtra(EXTRA_UPDATE_APK_URL, update.apkUrl)
            putExtra(EXTRA_UPDATE_NOTES, update.releaseNotes)
            putExtra(EXTRA_UPDATE_MANDATORY, update.mandatory)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val autoStartIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_UPDATE_VERSION_CODE, update.versionCode)
            putExtra(EXTRA_UPDATE_VERSION_NAME, update.versionName)
            putExtra(EXTRA_UPDATE_APK_URL, update.apkUrl)
            putExtra(EXTRA_UPDATE_NOTES, update.releaseNotes)
            putExtra(EXTRA_UPDATE_MANDATORY, update.mandatory)
            putExtra(EXTRA_AUTO_START_UPDATE, true)
        }
        val downloadPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID + 1,
            autoStartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = context.getString(R.string.update_available_notif_title, update.versionName)
        val body = update.releaseNotes.ifBlank {
            context.getString(R.string.update_available_notif_body)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.drawable.ic_launcher_foreground,
                context.getString(R.string.update_now_btn),
                downloadPendingIntent
            )
            .build()

        manager.notify(NOTIFICATION_ID, notification)
        prefs.edit()
            .putInt(KEY_NOTIFIED_VERSION_CODE, update.versionCode)
            .putString(KEY_NOTIFIED_VERSION_NAME, update.versionName)
            .apply()
        return true
    }

    fun extractUpdateFromIntent(intent: Intent?): AppUpdateInfo? {
        if (intent == null) return null
        val apkUrl = intent.getStringExtra(EXTRA_UPDATE_APK_URL)?.trim().orEmpty()
        val versionName = intent.getStringExtra(EXTRA_UPDATE_VERSION_NAME)?.trim().orEmpty()
        val versionCode = intent.getIntExtra(EXTRA_UPDATE_VERSION_CODE, 0)
        if (!apkUrl.startsWith("https://") || versionName.isBlank()) return null

        val notes = intent.getStringExtra(EXTRA_UPDATE_NOTES)?.trim().orEmpty()
        val mandatory = intent.getBooleanExtra(EXTRA_UPDATE_MANDATORY, false)
        return AppUpdateInfo(
            versionCode = versionCode,
            versionName = versionName,
            apkUrl = apkUrl,
            releaseNotes = notes.ifBlank { "A newer signed version of Share2YV is ready to install." },
            mandatory = mandatory
        )
    }
}
