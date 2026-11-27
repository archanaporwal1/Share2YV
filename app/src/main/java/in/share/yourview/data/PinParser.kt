package `in`.share.yourview.data

import android.net.Uri
import java.util.Locale

object PinParser {
    private val PIN_REGEX = Regex("^[A-Z0-9]{6}$")

    fun normalize(raw: String): String {
        return raw.trim()
            .uppercase(Locale.US)
            .filter { it in 'A'..'Z' || it in '0'..'9' }
            .take(6)
    }

    fun isValidPin(pin: String): Boolean {
        return PIN_REGEX.matches(pin.trim().uppercase(Locale.US))
    }

    /**
     * Extracts a 6-character alphanumeric Desktop PIN from:
     * - https://yourview.in/share/?pin=XXXXXX
     * - https://yourview.in/sharing/?pin=XXXXXX
     * - Any URL with a `pin` query parameter
     * - Raw 6-character alphanumeric strings
     */
    fun extractPin(rawValue: String?): String? {
        if (rawValue.isNullOrBlank()) return null
        val trimmed = rawValue.trim()

        // 1. Direct 6-character PIN
        val directUpper = trimmed.uppercase(Locale.US)
        if (PIN_REGEX.matches(directUpper)) {
            return directUpper
        }

        // 2. URL query parameter extraction
        val parsedUri = runCatching { Uri.parse(trimmed) }.getOrNull()
        val queryPin = parsedUri?.getQueryParameter("pin")?.trim()?.uppercase(Locale.US)
        if (queryPin != null && PIN_REGEX.matches(queryPin)) {
            return queryPin
        }

        // 3. Fallback regex extraction for malformed or partial share URLs
        val regexMatch = Regex("[?&]pin=([A-Za-z0-9]{6})(?:&|$)").find(trimmed)
        if (regexMatch != null) {
            return regexMatch.groupValues[1].uppercase(Locale.US)
        }

        return null
    }
}
