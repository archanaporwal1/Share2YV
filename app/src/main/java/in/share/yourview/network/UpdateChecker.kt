package `in`.share.yourview.network

import `in`.share.yourview.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String,
    val mandatory: Boolean
)

class UpdateChecker {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val manifestUrl = BuildConfig.UPDATE_MANIFEST_URL.trim()
        if (!manifestUrl.startsWith("https://")) return@withContext null

        val request = Request.Builder()
            .url(manifestUrl)
            .get()
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val raw = response.body?.string().orEmpty().trim()
                if (raw.isEmpty()) return@withContext null

                val json = JSONObject(raw)
                val remoteCode = json.optInt("versionCode", 0)
                val remoteName = json.optString("versionName", "").trim()
                val apkUrl = json.optString("apkUrl", "").trim()
                val notes = json.optString("releaseNotes", "").trim()
                val mandatory = json.optBoolean("mandatory", false)

                if (remoteCode > BuildConfig.VERSION_CODE &&
                    remoteName.isNotEmpty() &&
                    apkUrl.startsWith("https://")
                ) {
                    AppUpdateInfo(
                        versionCode = remoteCode,
                        versionName = remoteName,
                        apkUrl = apkUrl,
                        releaseNotes = notes.ifBlank { "A newer signed version of Share2YV is ready to install." },
                        mandatory = mandatory
                    )
                } else {
                    null
                }
            }
        }.getOrNull()
    }
}
