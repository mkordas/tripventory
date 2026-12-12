package io.tripventory.shared.domain

/**
 * TV-378: the optional first name kept in the profile, used only for booking matching (TV-354).
 * Lengths count Unicode code points so a surrogate pair is one character, matching PostgreSQL `VARCHAR(100)`.
 */
object ProfileFirstName {
    const val MAX_LENGTH = 100
    const val SOURCE_GOOGLE = "GOOGLE"
    const val SOURCE_USER = "USER"

    /** Number of Unicode code points in [text] (a surrogate pair counts once). */
    fun codePointCount(text: String): Int {
        var count = 0
        var index = 0
        while (index < text.length) {
            val high = text[index]
            index += if (high.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1
            count++
        }
        return count
    }

    private fun truncate(text: String, maxCodePoints: Int): String {
        var count = 0
        var index = 0
        while (index < text.length && count < maxCodePoints) {
            val high = text[index]
            index += if (high.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1
            count++
        }
        return text.substring(0, index)
    }

    /** The name a Google sign-in provides: the trimmed `given_name`, else the first word of `name`, else null. */
    fun fromGoogleClaims(givenName: String?, fullName: String?): String? {
        val given = givenName?.trim()?.takeIf(String::isNotEmpty)
        val candidate = given ?: fullName?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf(String::isNotEmpty)
        return candidate?.filterNot(Char::isISOControl)?.trim()?.takeIf(String::isNotEmpty)?.let { truncate(it, MAX_LENGTH) }
    }

    /**
     * Normalizes a user-typed value: trimmed, blank means "clear" (null).
     * Throws [IllegalArgumentException] with a user-safe message when over-long.
     */
    fun normalizeUserInput(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        require(trimmed.none(Char::isISOControl)) { "Your first name can't contain control characters." }
        require(codePointCount(trimmed) <= MAX_LENGTH) { "Your first name can be at most $MAX_LENGTH characters." }
        return trimmed
    }
}
