package io.tripventory.dashboard.application

import io.tripventory.countries.application.FlightLanding
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

class OverviewAirportIatasTest {
    @Test
    fun `one date check per destination preserves direct constituent and propagated credits`() {
        val country = UUID.randomUUID()
        val constituent = UUID.randomUUID()
        val parent = UUID.randomUUID()
        fun landing(code: String, date: String) = FlightLanding(
            UUID.randomUUID(), "AB1", "AAA", code, country, "Example", null, date, null, true,
            constituentId = constituent,
        )
        val current = landing("BBB", "2024-01-01")
        val past = landing("CCC", "2023-01-01")
        val rows = listOf(current, past, landing(" ", "2024"))
        val events = rows.map {
            AnalyticsEvidence(parent.toString(), AnalyticsKind.COUNTRY, null, false,
                AnalyticsSource(AnalyticsKind.COUNTRY, it.flightId.toString(), EvidenceSourceKind.FLIGHT))
        }
        var checks = 0
        val visible = mapOf(parent.toString() to parent)
        val result = overviewAirportIatas(rows, events + events, visible) { checks++; it.startsWith("2024") }
        assertEquals(2, checks)
        assertEquals(listOf(country, constituent, parent).associateWith { setOf("BBB") }, result)
        assertEquals(setOf("BBB", "CCC"), overviewAirportIatas(rows, events, visible) { true }[parent])
        assertEquals(null, overviewAirportIatas(rows, events, emptyMap()) { true }[parent])
    }
}
