package `in`.share.yourview.network

import android.content.Context
import android.net.Uri
import `in`.share.yourview.data.PinParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface DesktopHeartbeatResult {
    data object Connected : DesktopHeartbeatResult
    data class Offline(val reason: String) : DesktopHeartbeatResult
    data class NetworkError(val message: String) : DesktopHeartbeatResult
}

sealed interface UploadResult {
    data class Success(val serverFile: String) : UploadResult
    data class Failure(val errorMessage: String) : UploadResult
}

class UploadRepository(private val context: Context) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(90, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun checkDesktopSession(rawPin: String): DesktopHeartbeatResult = withContext(Dispatchers.IO) {
        val pin = PinParser.normalize(rawPin)
        if (!PinParser.isValidPin(pin)) {
            return@withContext DesktopHeartbeatResult.Offline("Invalid 6-character PIN")
        }

        val url = "$CHECK_ENDPOINT?pin=$pin"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json, text/plain, */*")
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty().trim()
                if (!response.isSuccessful) {
                    return@withContext DesktopHeartbeatResult.Offline("HTTP ${response.code}")
                }
                if (body.isEmpty()) {
                    return@withContext DesktopHeartbeatResult.Connected
                }

                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json != null) {
                    val error = json.optString("error")
                    if (error.isNotBlank()) {
                        return@withContext DesktopHeartbeatResult.Offline(error)
                    }
                    val active = when {
                        json.has("connected") -> json.optBoolean("connected", false)
                        json.has("active") -> json.optBoolean("active", false)
                        json.has("valid") -> json.optBoolean("valid", false)
                        json.has("success") -> json.optBoolean("success", false)
                        json.has("status") -> {
                            val s = json.optString("status").lowercase()
                            s == "ok" || s == "connected" || s == "active" || s == "online"
                        }
                        else -> true
                    }
                    return@withContext if (active) {
                        DesktopHeartbeatResult.Connected
                    } else {
                        DesktopHeartbeatResult.Offline(json.optString("message", "Session not active"))
                    }
                }

                // Plain-text fallback if endpoint returns "OK" / "connected" / "1"
                val lower = body.lowercase()
                if (lower.contains("error") || lower.contains("invalid") || lower.contains("expired") || lower == "0" || lower == "false") {
                    DesktopHeartbeatResult.Offline(body.take(80))
                } else {
                    DesktopHeartbeatResult.Connected
                }
            }
        }.getOrElse { throwable ->
            DesktopHeartbeatResult.NetworkError(throwable.localizedMessage ?: "Network unavailable")
        }
    }

    /**
     * Streams file bytes directly from File or ContentResolver InputStream into OkHttp's
     * BufferedSink in chunks so large 50MB+ WhatsApp videos never trigger OutOfMemoryError.
     */
    suspend fun uploadFileStreaming(
        rawPin: String,
        localFilePathOrUri: String,
        displayName: String,
        mimeType: String,
        declaredSizeBytes: Long
    ): UploadResult = withContext(Dispatchers.IO) {
        val pin = PinParser.normalize(rawPin)
        if (!PinParser.isValidPin(pin)) {
            return@withContext UploadResult.Failure("Invalid or missing Desktop PIN")
        }

        val mediaType = mimeType.ifBlank { "application/octet-stream" }.toMediaTypeOrNull()
        val streamingBody = object : RequestBody() {
            override fun contentType() = mediaType

            override fun contentLength(): Long {
                val file = File(localFilePathOrUri)
                if (file.exists()) return file.length()
                return if (declaredSizeBytes > 0L) declaredSizeBytes else -1L
            }

            override fun writeTo(sink: BufferedSink) {
                val file = File(localFilePathOrUri)
                val inputStream = if (file.exists()) {
                    FileInputStream(file)
                } else {
                    val uri = Uri.parse(localFilePathOrUri)
                    context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open stream for $displayName")
                }

                inputStream.use { stream ->
                    stream.source().use { okioSource ->
                        sink.writeAll(okioSource)
                    }
                }
            }
        }

        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("pin", pin)
            .addFormDataPart("file", displayName, streamingBody)
            .build()

        val request = Request.Builder()
            .url(UPLOAD_ENDPOINT)
            .post(multipart)
            .header("Accept", "application/json")
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty().trim()
                val json = runCatching { JSONObject(rawBody) }.getOrNull()

                if (json != null) {
                    if (json.optBoolean("success", false)) {
                        val remoteFile = json.optString("file", displayName)
                        return@withContext UploadResult.Success(remoteFile)
                    }
                    val err = json.optString("error")
                    if (err.isNotBlank()) {
                        return@withContext UploadResult.Failure(err)
                    }
                }

                if (response.isSuccessful) {
                    UploadResult.Success(displayName)
                } else {
                    UploadResult.Failure("Upload failed (HTTP ${response.code})")
                }
            }
        }.getOrElse { err ->
            UploadResult.Failure(err.localizedMessage ?: "Connection failed during upload")
        }
    }

    companion object {
        const val CHECK_ENDPOINT = "https://yourview.in/share/check.php"
        const val UPLOAD_ENDPOINT = "https://yourview.in/share/upload.php"
    }
}
