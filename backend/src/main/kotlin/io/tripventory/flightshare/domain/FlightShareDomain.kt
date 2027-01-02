package io.tripventory.flightshare.domain

import io.tripventory.shared.flight.share.NearbyMatchSymbol
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import kotlin.math.abs

/** Pure cryptographic, code generation, and canonical codeshare matching primitives for Fly Together. */
object FlightShareCodes {
    const val SHARE_TOKEN_PREFIX = "tvf_"
    private const val SHORT_CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val MAX_SHORT_CODE_LENGTH = 6
    const val MAX_SHORT_CODE_ATTEMPTS = 12
    const val DEFAULT_ADMISSION_MINUTES = 10
    const val NEARBY_WINDOW_SECONDS = 60L
    const val POST_ARRIVAL_ACCESS_HOURS = 24L
    const val FALLBACK_NO_ARRIVAL_DAYS = 7L

    private val secureRandom = SecureRandom()
    private val tokenPattern = Regex("^[A-Za-z0-9_-]{16,160}$")

    fun generateShareToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return SHARE_TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun generateGuestToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return "tvg_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun isSyntacticallyValidShareToken(token: String?): Boolean =
        token != null && token.startsWith(SHARE_TOKEN_PREFIX) && tokenPattern.matches(token)

    fun isSyntacticallyValidGuestToken(token: String?): Boolean =
        token != null && token.startsWith("tvg_") && tokenPattern.matches(token)

    /** Unambiguous 6-char session short code formatted `K7M-4NP` (excludes 0/O/1/I). */
    fun generateShortCode(): String {
        val raw = buildString(MAX_SHORT_CODE_LENGTH) {
            repeat(MAX_SHORT_CODE_LENGTH) {
                append(SHORT_CODE_ALPHABET[secureRandom.nextInt(SHORT_CODE_ALPHABET.length)])
            }
        }
        return "${raw.substring(0, 3)}-${raw.substring(3, 6)}"
    }

    fun normalizeShortCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.uppercase().filter { it in SHORT_CODE_ALPHABET }
        if (cleaned.length != MAX_SHORT_CODE_LENGTH) return null
        return "${cleaned.substring(0, 3)}-${cleaned.substring(3, 6)}"
    }

    /** User-controlled personal pairing code formatted `TV-XXXX-XXXX`. */
    fun generatePairingCode(): String {
        val chars = buildString(8) {
            repeat(8) {
                append(SHORT_CODE_ALPHABET[secureRandom.nextInt(SHORT_CODE_ALPHABET.length)])
            }
        }
        return "TV-${chars.substring(0, 4)}-${chars.substring(4, 8)}"
    }

    fun normalizePairingCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val upper = raw.uppercase().removePrefix("TV-").removePrefix("TV")
        val cleaned = upper.filter { it in SHORT_CODE_ALPHABET }
        if (cleaned.length != 8) return null
        return "TV-${cleaned.substring(0, 4)}-${cleaned.substring(4, 8)}"
    }

    /** Opaque rotating 16-byte BLE discovery token (zero identity or flight details). */
    fun generateNearbyDiscoveryTokenHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun isValidNearbyTokenHex(raw: String?): Boolean =
        raw != null && raw.length == 32 && raw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    data class EphemeralMatchBadge(val symbolKey: String, val phrase: String, val number: String)

    fun generateNearbyBadge(): EphemeralMatchBadge {
        val symbol = NearbyMatchSymbol.entries[secureRandom.nextInt(NearbyMatchSymbol.entries.size)]
        val number = (10 + secureRandom.nextInt(90)).toString()
        return EphemeralMatchBadge(symbol.key, symbol.phraseEn, number)
    }

    fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun initialsOf(displayName: String): String {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (parts.isEmpty()) return "?"
        if (parts.size == 1) return parts[0].take(2).uppercase()
        return (parts[0].take(1) + parts.last().take(1)).uppercase()
    }

    private val avatarPaletteKeys = listOf("blue", "teal", "amber", "violet", "coral", "mint")

    fun avatarColorKeyFor(seed: String): String {
        val hash = sha256Hex(seed).take(4).toInt(16)
        return avatarPaletteKeys[hash % avatarPaletteKeys.size]
    }

    /**
     * Proposed single-flight link access lifetime: 24h after scheduled/confirmed arrival,
     * with a bounded 7-day fallback for date-only / missing arrival / disruption cases.
     */
    fun defaultAccessExpiry(now: Instant, latestArrivalAt: Instant?): Instant =
        if (latestArrivalAt != null && latestArrivalAt.isAfter(now)) {
            latestArrivalAt.plus(Duration.ofHours(POST_ARRIVAL_ACCESS_HOURS))
        } else {
            now.plus(Duration.ofDays(FALLBACK_NO_ARRIVAL_DAYS))
        }
}

/** Canonical matching for linking existing imported flights, including codeshares. */
object FlightCanonicalMatcher {
    private val maxTimeToleranceMinutes = 90L

    data class LegSignature(
        val originIata: String,
        val destinationIata: String,
        val serviceDate: String?, // YYYY-MM-DD
        val flightNumber: String,
        val operatingCarrierCode: String?,
        val scheduledDepartureAt: Instant?,
        val dateOnly: Boolean,
    )

    fun canonicalKey(sig: LegSignature): String {
        val datePart = sig.serviceDate?.take(10).orEmpty()
        val numPart = sig.flightNumber.replace(" ", "").uppercase().ifBlank { "UNSPEC" }
        val carrierPart = sig.operatingCarrierCode?.uppercase()?.ifBlank { "" }.orEmpty()
        return "${sig.originIata.uppercase()}-${sig.destinationIata.uppercase()}-$datePart-$numPart${if (carrierPart.isNotEmpty()) "-$carrierPart" else ""}"
    }

    /**
     * Two records represent the same physical flight when route and local service date match AND
     * either:
     *  - normalized flight numbers match, OR
     *  - operating carrier matches, OR
     *  - both are timed and scheduled departures are within ±90 minutes (handles codeshares).
     */
    fun isSamePhysicalFlight(a: LegSignature, b: LegSignature): Boolean {
        if (!a.originIata.equals(b.originIata, ignoreCase = true)) return false
        if (!a.destinationIata.equals(b.destinationIata, ignoreCase = true)) return false
        val dateA = a.serviceDate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val dateB = b.serviceDate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (dateA == null || dateB == null || dateA != dateB) return false

        val numA = a.flightNumber.replace(" ", "").uppercase()
        val numB = b.flightNumber.replace(" ", "").uppercase()
        if (numA.isNotBlank() && numB.isNotBlank() && numA == numB) return true

        val opA = a.operatingCarrierCode?.trim()?.uppercase().orEmpty()
        val opB = b.operatingCarrierCode?.trim()?.uppercase().orEmpty()
        if (opA.isNotBlank() && opB.isNotBlank() && opA == opB) {
            if (a.scheduledDepartureAt != null && b.scheduledDepartureAt != null) {
                return abs(Duration.between(a.scheduledDepartureAt, b.scheduledDepartureAt).toMinutes()) <= maxTimeToleranceMinutes
            }
            return true
        }

        if (a.scheduledDepartureAt != null && b.scheduledDepartureAt != null) {
            return abs(Duration.between(a.scheduledDepartureAt, b.scheduledDepartureAt).toMinutes()) <= maxTimeToleranceMinutes
        }
        return a.dateOnly && b.dateOnly
    }
}
