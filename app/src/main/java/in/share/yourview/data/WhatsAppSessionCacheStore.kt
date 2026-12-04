package `in`.share.yourview.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class WhatsAppSessionSnapshot(
    val accountSlot: Int,
    val cookiesByUrl: Map<String, String> = emptyMap(),
    val localStorage: Map<String, String> = emptyMap(),
    val updatedAtEpochMs: Long = 0L
)

interface SessionPayloadCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(encoded: String): String?
}

private class AndroidKeyStoreSessionCipher : SessionPayloadCipher {
    override fun encrypt(plaintext: String): String {
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
            val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(
                cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8)),
                Base64.NO_WRAP
            )
            "$PREFIX_ENC$ivB64:$dataB64"
        }.getOrElse {
            val rawB64 = Base64.encodeToString(plaintext.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
            "$PREFIX_RAW$rawB64"
        }
    }

    override fun decrypt(encoded: String): String? {
        return when {
            encoded.startsWith(PREFIX_ENC) -> runCatching {
                val payload = encoded.removePrefix(PREFIX_ENC)
                val parts = payload.split(':', limit = 2)
                if (parts.size != 2) return null
                val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
                String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            }.getOrNull()
            encoded.startsWith(PREFIX_RAW) -> runCatching {
                val bytes = Base64.decode(encoded.removePrefix(PREFIX_RAW), Base64.NO_WRAP)
                String(bytes, StandardCharsets.UTF_8)
            }.getOrNull()
            else -> runCatching {
                val parsed = Json.parseToJsonElement(encoded)
                if (parsed is JsonObject) encoded else null
            }.getOrNull()
        }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "share2yv_wa_session_vault_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFIX_ENC = "v1:"
        const val PREFIX_RAW = "raw:"
    }
}

/**
 * Persistent local cache for WhatsApp Web cookies and localStorage per account slot.
 * Stored inside [Context.getFilesDir] (so OS cache cleaners never wipe linked sessions) and
 * encrypted with AndroidKeyStore AES-256-GCM.
 */
class WhatsAppSessionCacheStore internal constructor(
    private val cacheDir: File,
    private val cipher: SessionPayloadCipher
) {
    constructor(context: Context) : this(
        cacheDir = File(context.applicationContext.filesDir, CACHE_FOLDER_NAME),
        cipher = AndroidKeyStoreSessionCipher()
    )

    private val memoryCache = ConcurrentHashMap<Int, WhatsAppSessionSnapshot>()
    private val slotLocks = ConcurrentHashMap<Int, Any>()

    private fun lockFor(slot: Int): Any = slotLocks.getOrPut(slot) { Any() }

    private fun snapshotFileFor(slot: Int): File {
        cacheDir.mkdirs()
        return File(cacheDir, "account_${slot}.dat")
    }

    private fun lastAccountFile(): File {
        cacheDir.mkdirs()
        return File(cacheDir, "last_account.txt")
    }

    fun getLastSelectedAccount(): Int {
        return runCatching {
            val file = lastAccountFile()
            if (!file.exists()) return 1
            file.readText(StandardCharsets.UTF_8).trim().toIntOrNull()?.takeIf { it in 1..3 } ?: 1
        }.getOrDefault(1)
    }

    fun setLastSelectedAccount(slot: Int) {
        if (slot !in 1..3) return
        runCatching {
            val target = lastAccountFile()
            val temp = File(target.parentFile, "${target.name}.tmp")
            temp.writeText(slot.toString(), StandardCharsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(slot.toString(), StandardCharsets.UTF_8)
                temp.delete()
            }
        }
    }

    fun loadSnapshot(slot: Int): WhatsAppSessionSnapshot? {
        memoryCache[slot]?.let { return it }
        synchronized(lockFor(slot)) {
            memoryCache[slot]?.let { return it }
            val file = snapshotFileFor(slot)
            if (!file.exists()) return null
            val encoded = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return null
            val json = cipher.decrypt(encoded) ?: return null
            val parsed = parseSnapshotJson(slot, json) ?: return null
            memoryCache[slot] = parsed
            return parsed
        }
    }

    fun hasSavedSession(slot: Int): Boolean {
        val snapshot = loadSnapshot(slot) ?: return false
        return hasAuthenticatedSessionKeys(snapshot.localStorage) ||
            snapshot.cookiesByUrl.values.any { it.isNotBlank() }
    }

    fun saveSnapshot(snapshot: WhatsAppSessionSnapshot) {
        synchronized(lockFor(snapshot.accountSlot)) {
            memoryCache[snapshot.accountSlot] = snapshot
            val json = encodeSnapshotJson(snapshot)
            val encrypted = cipher.encrypt(json)
            val target = snapshotFileFor(snapshot.accountSlot)
            val temp = File(target.parentFile, "${target.name}.tmp")
            runCatching {
                temp.writeText(encrypted, StandardCharsets.UTF_8)
                if (!temp.renameTo(target)) {
                    target.writeText(encrypted, StandardCharsets.UTF_8)
                    temp.delete()
                }
            }.onFailure {
                temp.delete()
            }
        }
    }

    fun saveFromCapture(
        slot: Int,
        cookiesByUrl: Map<String, String>?,
        localStorageJson: String?,
        isLoggedIn: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()
    ): WhatsAppSessionSnapshot {
        val parsedStorage = if (!localStorageJson.isNullOrBlank()) {
            parseLocalStorageJson(localStorageJson)
        } else {
            emptyMap()
        }
        synchronized(lockFor(slot)) {
            val existing = loadSnapshot(slot)
            val merged = mergeSnapshot(
                accountSlot = slot,
                existing = existing,
                cookiesByUrl = cookiesByUrl,
                localStorage = parsedStorage,
                isLoggedIn = isLoggedIn,
                nowEpochMs = nowEpochMs
            )
            saveSnapshot(merged)
            return merged
        }
    }

    fun captureCookiesOnlyAndSave(slot: Int, cookieManager: CookieManager) {
        val cookies = captureCookiesFromManager(cookieManager)
        if (cookies.isEmpty()) return
        synchronized(lockFor(slot)) {
            val existing = loadSnapshot(slot)
            val merged = mergeSnapshot(
                accountSlot = slot,
                existing = existing,
                cookiesByUrl = cookies,
                localStorage = emptyMap(),
                isLoggedIn = false,
                nowEpochMs = System.currentTimeMillis()
            )
            saveSnapshot(merged)
        }
    }

    fun captureCookiesFromManager(cookieManager: CookieManager): Map<String, String> {
        val out = linkedMapOf<String, String>()
        COOKIE_URLS.forEach { originUrl ->
            val raw = runCatching { cookieManager.getCookie(originUrl) }.getOrNull()?.trim().orEmpty()
            if (raw.isNotEmpty()) {
                out[originUrl] = raw
            }
        }
        return out
    }

    fun restoreCookiesIntoManager(slot: Int, cookieManager: CookieManager): Boolean {
        val snapshot = loadSnapshot(slot) ?: return false
        if (snapshot.cookiesByUrl.isEmpty()) return false
        var restoredAny = false
        runCatching {
            cookieManager.setAcceptCookie(true)
            snapshot.cookiesByUrl.forEach { (originUrl, rawCookieHeader) ->
                val targetUrl = targetCookieOriginFor(originUrl)
                val existingNames = parseCookieHeaderPairs(cookieManager.getCookie(targetUrl))
                    .map { it.first }
                    .toSet()
                val missingPairs = parseCookieHeaderPairs(rawCookieHeader)
                    .filterNot { (name, _) -> name in existingNames }
                if (missingPairs.isNotEmpty()) {
                    val missingHeader = missingPairs.joinToString("; ") { (k, v) -> "$k=$v" }
                    buildSetCookieStrings(originUrl, missingHeader).forEach { cookieLine ->
                        cookieManager.setCookie(targetUrl, cookieLine)
                        restoredAny = true
                    }
                }
            }
            if (restoredAny) {
                cookieManager.flush()
            }
        }
        return restoredAny
    }

    fun clearSession(slot: Int) {
        synchronized(lockFor(slot)) {
            memoryCache.remove(slot)
            val file = snapshotFileFor(slot)
            val temp = File(file.parentFile, "${file.name}.tmp")
            runCatching { temp.delete() }
            runCatching { file.delete() }
        }
    }

    companion object {
        private const val CACHE_FOLDER_NAME = "wa_session_cache"
        private const val MAX_STORAGE_ENTRY_LENGTH = 512 * 1024

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        val COOKIE_URLS = listOf(
            "https://web.whatsapp.com",
            "https://whatsapp.com",
            "https://.whatsapp.com",
            "https://whatsapp.net"
        )

        private val AUTH_LOCAL_STORAGE_KEYS = listOf(
            "WASecretBundle",
            "WAToken1",
            "WAToken2",
            "WANoiseInfo",
            "last-wid-md"
        )

        fun targetCookieOriginFor(originUrl: String): String {
            return if (originUrl.equals("https://.whatsapp.com", ignoreCase = true)) {
                "https://whatsapp.com"
            } else {
                originUrl
            }
        }

        fun parseCookieHeaderPairs(rawCookieHeader: String?): List<Pair<String, String>> {
            if (rawCookieHeader.isNullOrBlank()) return emptyList()
            return rawCookieHeader
                .split(';')
                .mapNotNull { segment ->
                    val trimmed = segment.trim()
                    if (trimmed.isEmpty()) return@mapNotNull null
                    val eqIdx = trimmed.indexOf('=')
                    if (eqIdx <= 0) return@mapNotNull null
                    val name = trimmed.substring(0, eqIdx).trim()
                    val value = trimmed.substring(eqIdx + 1).trim()
                    if (name.isEmpty()) null else name to value
                }
        }

        fun buildSetCookieStrings(originUrl: String, rawCookieHeader: String?): List<String> {
            val isDomainScoped = originUrl.equals("https://.whatsapp.com", ignoreCase = true) ||
                originUrl.equals("https://whatsapp.com", ignoreCase = true)
            return parseCookieHeaderPairs(rawCookieHeader).map { (name, value) ->
                if (name.startsWith("__Host-", ignoreCase = true) || !isDomainScoped) {
                    "$name=$value; Path=/; Secure; Max-Age=31536000"
                } else {
                    "$name=$value; Domain=.whatsapp.com; Path=/; Secure; Max-Age=31536000"
                }
            }
        }

        fun hasAuthenticatedSessionKeys(localStorage: Map<String, String>): Boolean {
            if (localStorage.isEmpty()) return false
            return AUTH_LOCAL_STORAGE_KEYS.any { key ->
                val value = localStorage[key]?.trim().orEmpty()
                value.isNotEmpty() && value != "null" && value != "\"\"" && value != "{}"
            }
        }

        fun parseLocalStorageJson(jsonPayload: String): Map<String, String> {
            if (jsonPayload.isBlank()) return emptyMap()
            return runCatching {
                val element = json.parseToJsonElement(jsonPayload)
                if (element !is JsonObject) return@runCatching emptyMap()
                val out = linkedMapOf<String, String>()
                element.forEach { (key, value) ->
                    if (key.isNotEmpty() && value !is JsonNull) {
                        val str = (value as? JsonPrimitive)?.contentOrNull ?: value.toString()
                        if (str.length <= MAX_STORAGE_ENTRY_LENGTH) {
                            out[key] = str
                        }
                    }
                }
                out
            }.getOrDefault(emptyMap())
        }

        fun mergeSnapshot(
            accountSlot: Int,
            existing: WhatsAppSessionSnapshot?,
            cookiesByUrl: Map<String, String>?,
            localStorage: Map<String, String>,
            isLoggedIn: Boolean,
            nowEpochMs: Long
        ): WhatsAppSessionSnapshot {
            val mergedCookies = linkedMapOf<String, String>()
            existing?.cookiesByUrl?.forEach { (url, value) ->
                if (value.isNotBlank()) mergedCookies[url] = value
            }
            cookiesByUrl?.forEach { (url, value) ->
                if (value.isNotBlank()) mergedCookies[url] = value
            }

            val existingStorage = existing?.localStorage.orEmpty()
            val mergedStorage = when {
                localStorage.isEmpty() -> existingStorage
                hasAuthenticatedSessionKeys(existingStorage) &&
                    !isLoggedIn &&
                    !hasAuthenticatedSessionKeys(localStorage) -> existingStorage
                else -> localStorage
            }

            return WhatsAppSessionSnapshot(
                accountSlot = accountSlot,
                cookiesByUrl = mergedCookies,
                localStorage = mergedStorage,
                updatedAtEpochMs = nowEpochMs
            )
        }

        fun encodeSnapshotJson(snapshot: WhatsAppSessionSnapshot): String {
            return json.encodeToString(snapshot)
        }

        fun parseSnapshotJson(fallbackSlot: Int, rawJson: String): WhatsAppSessionSnapshot? {
            return runCatching {
                val decoded = json.decodeFromString<WhatsAppSessionSnapshot>(rawJson)
                decoded.copy(
                    accountSlot = if (decoded.accountSlot in 1..3) decoded.accountSlot else fallbackSlot,
                    cookiesByUrl = decoded.cookiesByUrl.filter { it.key.isNotBlank() && it.value.isNotBlank() },
                    localStorage = decoded.localStorage.filter { it.key.isNotEmpty() }
                )
            }.getOrNull()
        }
    }
}
