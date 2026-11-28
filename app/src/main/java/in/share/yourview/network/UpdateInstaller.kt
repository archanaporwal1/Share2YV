package `in`.share.yourview.network

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

sealed class UpdateDownloadResult {
    data class Downloaded(val apkFile: File) : UpdateDownloadResult()
    data class Failed(val reason: String) : UpdateDownloadResult()
}

object UpdateInstaller {

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun downloadUpdateApk(
        context: Context,
        apkUrl: String,
        versionName: String,
        onProgress: (Float?) -> Unit
    ): UpdateDownloadResult = withContext(Dispatchers.IO) {
        if (!apkUrl.startsWith("https://")) {
            return@withContext UpdateDownloadResult.Failed("Invalid HTTPS update URL.")
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { oldFile ->
            if (oldFile.isFile && oldFile.name.endsWith(".apk")) {
                oldFile.delete()
            }
        }

        val safeVersion = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destFile = File(updatesDir, "Share2YV-v$safeVersion.apk")

        val request = Request.Builder()
            .url(apkUrl)
            .get()
            .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
            .build()

        runCatching {
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateDownloadResult.Failed("Download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: return@withContext UpdateDownloadResult.Failed("Empty APK download.")
                val totalBytes = body.contentLength()
                var downloaded = 0L
                val buffer = ByteArray(64 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val fraction = if (totalBytes > 0L) {
                                (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                null
                            }
                            withContext(Dispatchers.Main) { onProgress(fraction) }
                        }
                        output.flush()
                    }
                }
            }
            if (!destFile.exists() || destFile.length() < 1024L) {
                destFile.delete()
                return@withContext UpdateDownloadResult.Failed("Downloaded APK is incomplete.")
            }
            UpdateDownloadResult.Downloaded(destFile)
        }.getOrElse { err ->
            destFile.delete()
            UpdateDownloadResult.Failed("Download failed: ${err.localizedMessage ?: "network error"}")
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(permIntent) }
            return false
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(installIntent)
            true
        }.getOrDefault(false)
    }
}
