package `in`.share.yourview.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.pinDataStore: DataStore<Preferences> by preferencesDataStore(name = "share2yv_pin_vault")

enum class AppThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromStored(raw: String?): AppThemeMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

data class PairingPreferences(
    val activePin: String = "",
    val recentPins: List<String> = emptyList(),
    val instantShareEnabled: Boolean = true,
    val autoSendWhatsAppDownloads: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM
)

/**
 * Stores the active Desktop PIN, last 3 used PINs, instant-bridge toggles, and Light/Dark theme
 * preference in DataStore Preferences, with PINs encrypted via AndroidKeyStore AES-256-GCM.
 */
class PinPreferencesStore(private val context: Context) {

    private object Keys {
        val ACTIVE_PIN_ENC = stringPreferencesKey("active_pin_enc")
        val RECENT_PINS_ENC = stringPreferencesKey("recent_pins_enc")
        val INSTANT_SHARE = booleanPreferencesKey("instant_share_enabled")
        val AUTO_SEND_WA = booleanPreferencesKey("auto_send_wa_downloads")
        val THEME_MODE = stringPreferencesKey("app_theme_mode")
    }

    val preferencesFlow: Flow<PairingPreferences> = context.pinDataStore.data.map { prefs ->
        val activePin = prefs[Keys.ACTIVE_PIN_ENC]?.let(::decryptString).orEmpty()
        val recentJson = prefs[Keys.RECENT_PINS_ENC]?.let(::decryptString).orEmpty()
        val recentPins = parseRecentPins(recentJson)
        val instantShare = prefs[Keys.INSTANT_SHARE] ?: true
        val autoSend = prefs[Keys.AUTO_SEND_WA] ?: true
        val themeMode = AppThemeMode.fromStored(prefs[Keys.THEME_MODE])
        PairingPreferences(
            activePin = activePin,
            recentPins = recentPins,
            instantShareEnabled = instantShare,
            autoSendWhatsAppDownloads = autoSend,
            themeMode = themeMode
        )
    }

    suspend fun savePairedPin(rawPin: String) {
        val pin = PinParser.normalize(rawPin)
        if (!PinParser.isValidPin(pin)) return

        context.pinDataStore.edit { prefs ->
            val currentRecent = prefs[Keys.RECENT_PINS_ENC]?.let(::decryptString)
                ?.let(::parseRecentPins)
                .orEmpty()

            val updatedRecent = (listOf(pin) + currentRecent.filterNot { it == pin }).take(3)
            prefs[Keys.ACTIVE_PIN_ENC] = encryptString(pin)
            prefs[Keys.RECENT_PINS_ENC] = encryptString(JSONArray(updatedRecent).toString())
        }
    }

    suspend fun setInstantShareEnabled(enabled: Boolean) {
        context.pinDataStore.edit { prefs ->
            prefs[Keys.INSTANT_SHARE] = enabled
            prefs[Keys.AUTO_SEND_WA] = enabled
        }
    }

    suspend fun setAutoSendWhatsAppDownloads(enabled: Boolean) {
        context.pinDataStore.edit { prefs ->
            prefs[Keys.AUTO_SEND_WA] = enabled
        }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.pinDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun clearActivePin() {
        context.pinDataStore.edit { prefs ->
            prefs.remove(Keys.ACTIVE_PIN_ENC)
        }
    }

    private fun parseRecentPins(json: String): List<String> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val value = array.optString(i)
                    if (PinParser.isValidPin(value)) add(value)
                }
            }.take(3)
        }.getOrDefault(emptyList())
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

    private fun encryptString(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decryptString(encoded: String): String? {
        return runCatching {
            val parts = encoded.split(':', limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "share2yv_pin_vault_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
