package `in`.share.yourview.network

import android.content.Context
import android.content.Intent
import android.net.Uri

object UpdateInstaller {

    fun openPlayStoreListing(context: Context): Boolean {
        val pkg = context.packageName
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val playOpened = runCatching {
            context.startActivity(marketIntent)
            true
        }.getOrDefault(false)
        if (playOpened) return true

        val webPlayIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=$pkg")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(webPlayIntent)
            true
        }.getOrDefault(false)
    }

    fun openUpdateInBrowser(context: Context, apkUrl: String): Boolean {
        return openPlayStoreListing(context)
    }
}
