package io.tripventory.compose.settings

import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextLiveSharing
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.livemoments.LiveConsentKind
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Consent windows the owner can pick; the server allows at most 30 days (TV-1051). */
internal val LIVE_SHARING_DURATION_DAYS: List<Int> = listOf(1, 7, 14, 30)

internal const val LIVE_SHARING_DEFAULT_DAYS: Int = 14

/** Display order of the consent kinds. */
internal val LIVE_SHARING_KINDS: List<LiveConsentKind> = listOf(
    LiveConsentKind.PLACES,
    LiveConsentKind.FLIGHTS,
    LiveConsentKind.COLLECTIBLES,
    LiveConsentKind.UPCOMING,
    LiveConsentKind.NOTIFICATION_DETAIL,
)

internal fun liveSharingKindLabelKey(kind: LiveConsentKind): String = when (kind) {
    LiveConsentKind.PLACES -> UiTextLiveSharing.KIND_PLACES
    LiveConsentKind.FLIGHTS -> UiTextLiveSharing.KIND_FLIGHTS
    LiveConsentKind.COLLECTIBLES -> UiTextLiveSharing.KIND_COLLECTIBLES
    LiveConsentKind.UPCOMING -> UiTextLiveSharing.KIND_UPCOMING
    LiveConsentKind.NOTIFICATION_DETAIL -> UiTextLiveSharing.KIND_NOTIFICATION_DETAIL
}

/** The consent of [kind] that is active at [now]; anything missing, unparsable or expired is off (fail closed). */
internal fun activeConsent(circle: SharingCircleDto, kind: LiveConsentKind, now: Instant): CircleConsentDto? =
    circle.consents.firstOrNull { it.kind == kind && parseInstant(it.expiresAt)?.let { end -> end > now } == true }

/** Longest remaining window of the circle, used to preselect a duration chip. */
internal fun selectedDurationDays(circle: SharingCircleDto, now: Instant): Int {
    val remaining = circle.consents.mapNotNull { parseInstant(it.expiresAt) }.filter { it > now }.maxOrNull()
        ?: return LIVE_SHARING_DEFAULT_DAYS
    val left = remaining - now
    return LIVE_SHARING_DURATION_DAYS.firstOrNull { left <= it.days } ?: LIVE_SHARING_DURATION_DAYS.last()
}

/** Time left as a zone-free phrase, so Wasm and every host show the same thing. */
internal fun remainingLabel(expiresAt: String, now: Instant, strings: UiStrings): String {
    val end = parseInstant(expiresAt) ?: return ""
    val left = end - now
    return when {
        left >= 1.days -> strings.text(UiTextLiveSharing.LEFT_DAYS, (left.inWholeHours + 23) / 24)
        left >= 1.hours -> strings.text(UiTextLiveSharing.LEFT_HOURS, left.inWholeHours)
        else -> strings.text(UiTextLiveSharing.LEFT_SOON)
    }
}

/** ISO instant [days] ahead of [now] for a grant or an expiry change. */
internal fun expiryAfterDays(now: Instant, days: Int): String = (now + days.days).toString()

/** Links that are still active at [now]. */
internal fun activeLinks(circle: SharingCircleDto, now: Instant) =
    circle.links.filter { parseInstant(it.expiresAt)?.let { end -> end > now } == true }

private fun parseInstant(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()
