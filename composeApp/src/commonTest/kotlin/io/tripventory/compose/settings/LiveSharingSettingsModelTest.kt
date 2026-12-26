package io.tripventory.compose.settings

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.CircleLinkDto
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.livemoments.LiveConsentKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class LiveSharingSettingsModelTest {
    private val now = Instant.parse("2026-12-26T10:00:00Z")
    private val en = UiStrings(UiLanguages.supported.first { it.code == "en" })

    private fun circle(
        consents: List<CircleConsentDto> = emptyList(),
        links: List<CircleLinkDto> = emptyList(),
    ) = SharingCircleDto("c1", "Family", now.toString(), consents, links)

    private fun consent(kind: LiveConsentKind, expires: Instant) =
        CircleConsentDto(kind, (now - 1.hours).toString(), expires.toString())

    @Test
    fun `expired or malformed consent counts as off`() {
        val c = circle(
            listOf(
                consent(LiveConsentKind.PLACES, now + 2.days),
                consent(LiveConsentKind.FLIGHTS, now - 1.minutes),
                CircleConsentDto(LiveConsentKind.UPCOMING, now.toString(), "not-a-date"),
            ),
        )
        assertNotNull(activeConsent(c, LiveConsentKind.PLACES, now))
        assertNull(activeConsent(c, LiveConsentKind.FLIGHTS, now))
        assertNull(activeConsent(c, LiveConsentKind.UPCOMING, now))
        assertNull(activeConsent(c, LiveConsentKind.COLLECTIBLES, now))
    }

    @Test
    fun `remaining time is shown in days, hours or under an hour`() {
        assertEquals("14 d left", remainingLabel((now + 14.days).toString(), now, en))
        assertEquals("2 d left", remainingLabel((now + 1.days + 2.hours).toString(), now, en))
        assertEquals("5 h left", remainingLabel((now + 5.hours + 30.minutes).toString(), now, en))
        assertEquals("Under 1 h left", remainingLabel((now + 20.minutes).toString(), now, en))
    }

    @Test
    fun `duration chip follows the longest active consent and defaults to 14 days`() {
        assertEquals(LIVE_SHARING_DEFAULT_DAYS, selectedDurationDays(circle(), now))
        val c = circle(
            listOf(consent(LiveConsentKind.PLACES, now + 6.days), consent(LiveConsentKind.FLIGHTS, now + 20.hours)),
        )
        assertEquals(7, selectedDurationDays(c, now))
        assertEquals(30, selectedDurationDays(circle(listOf(consent(LiveConsentKind.PLACES, now + 90.days))), now))
    }

    @Test
    fun `expired links are not listed and expiry is an ISO instant`() {
        val c = circle(
            links = listOf(
                CircleLinkDto("live", now.toString(), (now + 1.days).toString()),
                CircleLinkDto("old", now.toString(), (now - 1.minutes).toString()),
            ),
        )
        assertEquals(listOf("live"), activeLinks(c, now).map { it.id })
        assertEquals(now + 7.days, Instant.parse(expiryAfterDays(now, 7)))
    }

    @Test
    fun `every consent kind has a label in all seven locales`() {
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            LIVE_SHARING_KINDS.forEach { kind ->
                val key = liveSharingKindLabelKey(kind)
                assertTrue(strings.ownTranslations().containsKey(key), "${lang.code} lacks $key")
            }
        }
        assertEquals(LiveConsentKind.entries.toSet(), LIVE_SHARING_KINDS.toSet())
    }
}
