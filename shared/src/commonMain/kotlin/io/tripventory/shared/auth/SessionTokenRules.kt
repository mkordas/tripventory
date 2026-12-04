package io.tripventory.shared.auth

/**
 * Pure multiplatform rules for first-party session tokens.
 * Tokens are opaque random strings with explicit prefixes so access tokens, refresh tokens,
 * and external OIDC JWTs are never confused.
 */
object SessionTokenRules {
    const val ACCESS_TOKEN_PREFIX = "tvs_at_"
    const val REFRESH_TOKEN_PREFIX = "tvs_rt_"
    const val SESSION_CSRF_HEADER = "X-Tripventory-Session"
    const val SESSION_CSRF_HEADER_VALUE = "1"
    const val DEFAULT_REFRESH_SKEW_MILLIS = 60_000L

    private val opaqueSuffixPattern = Regex("[A-Za-z0-9_-]{32,128}")

    fun isFirstPartyAccessToken(token: String?): Boolean =
        token != null &&
            token.startsWith(ACCESS_TOKEN_PREFIX) &&
            opaqueSuffixPattern.matches(token.removePrefix(ACCESS_TOKEN_PREFIX))

    fun isFirstPartyRefreshToken(token: String?): Boolean =
        token != null &&
            token.startsWith(REFRESH_TOKEN_PREFIX) &&
            opaqueSuffixPattern.matches(token.removePrefix(REFRESH_TOKEN_PREFIX))

    /**
     * Returns true when an access token is already expired or within [refreshSkewMillis] of expiry.
     * Fails safe (returns true) when expiry metadata is missing or non-positive.
     */
    fun shouldRefreshAccessToken(
        nowEpochMillis: Long,
        expiresAtEpochMillis: Long?,
        refreshSkewMillis: Long = DEFAULT_REFRESH_SKEW_MILLIS
    ): Boolean {
        require(refreshSkewMillis >= 0L) { "Refresh skew must be non-negative" }
        if (expiresAtEpochMillis == null || expiresAtEpochMillis <= 0L) return true
        return nowEpochMillis >= expiresAtEpochMillis - refreshSkewMillis
    }

    /**
     * Parses a strict RFC-3339 / ISO-8601 UTC instant (for example `2026-12-04T15:30:00Z` or with
     * fractional seconds) into epoch milliseconds without relying on JVM-only `java.time`.
     */
    fun parseIsoUtcEpochMillis(isoUtc: String): Long? {
        val match = ISO_UTC_REGEX.matchEntire(isoUtc.trim()) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].toIntOrNull() ?: return null
        val minute = match.groupValues[5].toIntOrNull() ?: return null
        val second = match.groupValues[6].toIntOrNull() ?: return null
        if (year !in 1970..2200 || month !in 1..12 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
            return null
        }
        val maxDay = daysInMonth(year, month)
        if (day !in 1..maxDay) return null

        val fractionDigits = match.groupValues[7]
        val millis = if (fractionDigits.isEmpty()) {
            0L
        } else {
            val normalized = fractionDigits.padEnd(3, '0').take(3)
            normalized.toLongOrNull() ?: return null
        }

        val epochDays = daysSinceUnixEpoch(year, month, day)
        val totalSeconds = epochDays * 86_400L + hour * 3_600L + minute * 60L + second
        return totalSeconds * 1_000L + millis
    }

    private val ISO_UTC_REGEX = Regex("(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,9}))?Z")

    private fun isLeapYear(year: Int): Boolean =
        year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        2 -> if (isLeapYear(year)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    // Howard Hinnant's civil-from-days inverse algorithm (proleptic Gregorian calendar).
    private fun daysSinceUnixEpoch(year: Int, month: Int, day: Int): Long {
        val adjustedYear = if (month <= 2) year - 1 else year
        val era = (if (adjustedYear >= 0) adjustedYear else adjustedYear - 399) / 400
        val yearOfEra = adjustedYear - era * 400
        val adjustedMonth = month + if (month > 2) -3 else 9
        val dayOfYear = (153 * adjustedMonth + 2) / 5 + day - 1
        val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era.toLong() * 146_097L + dayOfEra.toLong() - 719_468L
    }
}
