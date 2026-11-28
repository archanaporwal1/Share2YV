package `in`.share.yourview.network

import android.content.Context
import android.content.Intent
import android.net.Uri

object UpdateInstaller {

    fun openUpdateInBrowser(context: Context, apkUrl: String): Boolean {
        val trimmed = apkUrl.trim()
        if (!trimmed.startsWith("https://")) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
