package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset

class FlightPeriodsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `flight periods switch open and filter on desktop`() = withFailureArtifact {
        verifyPeriods(phone = false,
            history = { captureEvidence("flight-period-history-wide", stable = true) },
            filtered = { captureEvidence("flight-period-filtered-wide", stable = true) })
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `flight periods switch open and filter with touch`() = withFailureArtifact {
        verifyPeriods(phone = true,
            history = { captureEvidence("flight-period-history-phone", stable = true) },
            filtered = { captureEvidence("flight-period-filtered-phone", stable = true) })
    }

    private fun verifyPeriods(phone: Boolean, history: () -> Unit, filtered: () -> Unit) {
        val next = LocalDate.now(ZoneOffset.UTC).plusDays(14)
        val later = next.plusDays(28)
        fun id(body: String) = JsonParser.parseString(body).asJsonObject.get("id").asString
        val pastId = id(seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40"))
        val laterId = id(seedManualFlight("LO3002", "FRA", "KRK", "${later}T10:00", "${later}T11:45", status = "PLANNED"))
        val nextId = id(seedManualFlight("LO3004", "KRK", "CDG", "${next}T08:00", "${next}T10:30", status = "PLANNED"))
        val inset = if (phone) 96.0 else 0.0
        val cards = page.locator("[id^='flight-item-']")
        val upcoming = page.locator("#flight-period-upcoming")
        val past = page.locator("#flight-period-history")
        val nextCard = page.locator("#flight-item-$nextId")
        val laterCard = page.locator("#flight-item-$laterId")
        val pastCard = page.locator("#flight-item-$pastId")
        fun tap(target: Locator) {
            if (phone) target.tapComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
            else target.clickComposeInMainList(minimumStableMillis = 350L)
        }
        fun revealCard(target: Locator) {
            target.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
            val card = requireNotNull(target.boundingBox())
            val viewport = requireNotNull(page.locator("#main-scroll-list").boundingBox())
            assertTrue(card.y >= viewport.y && card.y + card.height <= viewport.y + viewport.height + 1,
                "The entire card must be in the actual list viewport")
        }
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        assertThat(upcoming).containsText("Upcoming")
        assertThat(past).containsText("History")
        assertThat(cards.first()).containsText("LO3004")
        assertThat(nextCard).containsText("Next flight")
        tap(past)
        revealCard(pastCard)
        assertThat(cards.first()).containsText("LH1363")
        assertEquals(0, nextCard.count())
        history()
        tap(upcoming)
        revealCard(nextCard)
        tap(nextCard)
        page.waitForCondition { page.url().contains("#/flights/$nextId") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText("LO3004", Page.GetByTextOptions().setExact(true)).waitFor()

        // A later matching flight must not be re-labelled as the actual next departure.
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.fillCompose("Search flights", "LO3002", inMainList = true)
        page.keyboard().press("Tab")
        revealCard(laterCard)
        assertThat(laterCard).containsText("LO3002")
        assertThat(laterCard).not().containsText("Next flight")
        assertEquals(0, nextCard.count())
        assertEquals(0, pastCard.count())
        filtered()
    }
}
