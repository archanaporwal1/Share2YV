package `in`.share.yourview.network

import `in`.share.yourview.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String,
    val mandatory: Boolean
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val info: AppUpdateInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data class Error(val reason: String, val httpCode: Int? = null) : UpdateCheckResult()
}

@Serializable
private data class RemoteManifestPayload(
    val versionCode: Int = 0,
    val versionName: String = "",
    val apkUrl: String = "",
    val releaseNotes: String = "",
    val mandatory: Boolean = false
)

@Serializable
private data class GitHubReleaseAssetPayload(
    val name: String = "",
    @SerialName("browser_download_url")
    val browserDownloadUrl: String = ""
)

@Serializable
private data class GitHubReleasePayload(
    @SerialName("tag_name")
    val tagName: String = "",
    val draft: Boolean = false,
    val body: String = "",
    val assets: List<GitHubReleaseAssetPayload> = emptyList()
)

class UpdateChecker {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(): AppUpdateInfo? {
        return (checkForUpdateResult(preferFresh = false) as? UpdateCheckResult.UpdateAvailable)?.info
    }

    suspend fun checkForUpdateResult(preferFresh: Boolean = false): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            val manifestUrl = BuildConfig.UPDATE_MANIFEST_URL.trim()
            val githubRepo = BuildConfig.GITHUB_REPOSITORY.trim()
                .ifBlank { extractGitHubRepo(manifestUrl).orEmpty() }

            var manifestResult: UpdateCheckResult? = null
            if (manifestUrl.startsWith("https://")) {
                manifestResult = fetchManifestResult(
                    url = manifestUrl,
                    currentCode = BuildConfig.VERSION_CODE,
                    currentName = BuildConfig.VERSION_NAME
                )
                if (manifestResult is UpdateCheckResult.UpdateAvailable) {
                    return@withContext manifestResult
                }
            }

            // Fallback to GitHub Releases API if manifest failed (404 / non-GitHub default URL / cache lag)
            val shouldCheckGitHubApi = githubRepo.isNotBlank() &&
                (manifestResult == null || manifestResult is UpdateCheckResult.Error || preferFresh)

            if (shouldCheckGitHubApi) {
                val apiResult = fetchGitHubReleaseResult(
                    repoSlug = githubRepo,
                    currentCode = BuildConfig.VERSION_CODE,
                    currentName = BuildConfig.VERSION_NAME
                )
                if (apiResult is UpdateCheckResult.UpdateAvailable || apiResult is UpdateCheckResult.UpToDate) {
                    return@withContext apiResult
                }
                if (manifestResult == null || manifestResult is UpdateCheckResult.Error) {
                    return@withContext apiResult
                }
            }

            manifestResult ?: UpdateCheckResult.Error("Update feed is not configured.")
        }

    private fun fetchManifestResult(
        url: String,
        currentCode: Int,
        currentName: String
    ): UpdateCheckResult {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .header("User-Agent", "Share2YV-Android/$currentName")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return UpdateCheckResult.Error(
                        reason = formatHttpError(response.code, url.contains("github.com", ignoreCase = true)),
                        httpCode = response.code
                    )
                }
                val raw = response.body?.string().orEmpty().trim()
                if (raw.isEmpty()) {
                    return UpdateCheckResult.Error("Empty update manifest response.")
                }
                parseManifestJson(raw, currentCode, currentName)
            }
        } catch (exc: Exception) {
            UpdateCheckResult.Error("Unable to check for updates: ${exc.localizedMessage ?: "network error"}")
        }
    }

    private fun fetchGitHubReleaseResult(
        repoSlug: String,
        currentCode: Int,
        currentName: String
    ): UpdateCheckResult {
        val cleanRepo = repoSlug.trim().trim('/')
        val apiUrl = "https://api.github.com/repos/$cleanRepo/releases/latest"
        val request = Request.Builder()
            .url(apiUrl)
            .get()
            .header("Accept", "application/vnd.github+json")
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .header("User-Agent", "Share2YV-Android/$currentName")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return UpdateCheckResult.Error(
                        reason = formatHttpError(response.code, isGitHub = true),
                        httpCode = response.code
                    )
                }
                val raw = response.body?.string().orEmpty().trim()
                if (raw.isEmpty()) {
                    return UpdateCheckResult.Error("GitHub Releases returned an empty response.")
                }
                parseGitHubReleaseJson(raw, currentCode, currentName)
            }
        } catch (exc: Exception) {
            UpdateCheckResult.Error("Unable to reach GitHub Releases: ${exc.localizedMessage ?: "network error"}")
        }
    }

    companion object {
        private val jsonParser = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }
        private val GITHUB_REPO_URL_REGEX = Regex("""https?://(?:www\.)?github\.com/([^/]+/[^/]+)/?.*""")
        private val RELEASE_TAG_REGEX = Regex("""^v?(\d+(?:\.\d+){1,2})(?:-b(\d+))?.*$""")

        fun extractGitHubRepo(url: String): String? {
            val match = GITHUB_REPO_URL_REGEX.find(url.trim()) ?: return null
            val slug = match.groupValues.getOrNull(1)?.trim('/') ?: return null
            return slug.takeIf { it.contains('/') }
        }

        fun compareSemver(a: String, b: String): Int {
            val aParts = Regex("""\d+""").findAll(a).mapNotNull { it.value.toIntOrNull() }.toList()
            val bParts = Regex("""\d+""").findAll(b).mapNotNull { it.value.toIntOrNull() }.toList()
            val maxLen = maxOf(aParts.size, bParts.size, 3)
            for (i in 0 until maxLen) {
                val av = aParts.getOrElse(i) { 0 }
                val bv = bParts.getOrElse(i) { 0 }
                if (av != bv) return av.compareTo(bv)
            }
            return 0
        }

        fun isNewerVersion(
            remoteCode: Int,
            remoteName: String,
            currentCode: Int,
            currentName: String
        ): Boolean {
            if (remoteCode > currentCode) return true
            return compareSemver(remoteName, currentName) > 0
        }

        fun parseManifestJson(
            raw: String,
            currentCode: Int,
            currentName: String
        ): UpdateCheckResult {
            return try {
                val payload = jsonParser.decodeFromString<RemoteManifestPayload>(raw)
                val remoteCode = payload.versionCode
                val remoteName = payload.versionName.trim().removePrefix("v")
                val apkUrl = payload.apkUrl.trim()
                val notes = payload.releaseNotes.trim()

                if (remoteName.isEmpty() || !apkUrl.startsWith("https://")) {
                    return UpdateCheckResult.Error("Invalid update manifest format.")
                }

                if (isNewerVersion(remoteCode, remoteName, currentCode, currentName)) {
                    val effectiveCode = if (remoteCode > 0) remoteCode else currentCode + 1
                    UpdateCheckResult.UpdateAvailable(
                        AppUpdateInfo(
                            versionCode = effectiveCode,
                            versionName = remoteName,
                            apkUrl = apkUrl,
                            releaseNotes = notes.ifBlank {
                                "A newer signed version of Share2YV is ready to install."
                            },
                            mandatory = payload.mandatory
                        )
                    )
                } else {
                    UpdateCheckResult.UpToDate
                }
            } catch (_: Exception) {
                UpdateCheckResult.Error("Malformed update manifest.")
            }
        }

        fun parseGitHubReleaseJson(
            raw: String,
            currentCode: Int,
            currentName: String
        ): UpdateCheckResult {
            return try {
                val payload = jsonParser.decodeFromString<GitHubReleasePayload>(raw)
                if (payload.draft) {
                    return UpdateCheckResult.UpToDate
                }

                val tagName = payload.tagName.trim()
                val tagMatch = RELEASE_TAG_REGEX.matchEntire(tagName)
                val remoteName = tagMatch?.groupValues?.getOrNull(1)?.trim()
                    ?: tagName.removePrefix("v").substringBefore("-").trim()
                val parsedCode = tagMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0

                if (remoteName.isBlank()) {
                    return UpdateCheckResult.UpToDate
                }

                val signedAsset = payload.assets.firstOrNull {
                    it.browserDownloadUrl.startsWith("https://") &&
                        it.name.contains("-signed.apk", ignoreCase = true)
                }
                val fallbackAsset = payload.assets.firstOrNull {
                    it.browserDownloadUrl.startsWith("https://") &&
                        it.name.endsWith(".apk", ignoreCase = true)
                }
                val apkUrl = (signedAsset ?: fallbackAsset)?.browserDownloadUrl?.trim()
                    ?: return UpdateCheckResult.UpToDate

                if (!isNewerVersion(parsedCode, remoteName, currentCode, currentName)) {
                    return UpdateCheckResult.UpToDate
                }

                val body = payload.body.trim()
                val notes = if (body.isNotBlank()) {
                    body.lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .take(4)
                        .joinToString("\n")
                } else {
                    "A newer signed version of Share2YV ($tagName) is ready to install."
                }

                val effectiveCode = if (parsedCode > 0) parsedCode else currentCode + 1
                UpdateCheckResult.UpdateAvailable(
                    AppUpdateInfo(
                        versionCode = effectiveCode,
                        versionName = remoteName,
                        apkUrl = apkUrl,
                        releaseNotes = notes,
                        mandatory = false
                    )
                )
            } catch (_: Exception) {
                UpdateCheckResult.Error("Malformed GitHub Release payload.")
            }
        }

        private fun formatHttpError(code: Int, isGitHub: Boolean): String = when {
            isGitHub && (code == 401 || code == 403 || code == 404) ->
                "GitHub release unavailable (HTTP $code). Ensure repository releases are public."
            code == 404 -> "Update feed not found (HTTP 404)."
            else -> "Update check failed (HTTP $code)."
        }
    }
}
