package io.tripventory.dashboard.application

import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.domain.analytics.AnalyticsEntityItem
import io.tripventory.shared.domain.analytics.AnalyticsItemKind
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

class TravelAnalyticsReadServiceTest {
    @Test
    fun `period forms are exclusive and preserve explicit kind`() {
        assertEquals(AnalyticsPeriod.Lifetime, parseAnalyticsPeriod(TravelAnalyticsPeriodRequest()))
        assertEquals(AnalyticsPeriod.Month(2024, 2), parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(year = 2024, month = 2)))
        assertEquals(AnalyticsPeriod.Range(LocalDate(2024, 1, 1), LocalDate(2024, 12, 31)),
            parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(from = "2024-01-01", to = "2024-12-31")))
        assertThrows(IllegalArgumentException::class.java) { parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(month = 2)) }
        assertThrows(IllegalArgumentException::class.java) { parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(year = 2024, through = 2025)) }
        assertThrows(IllegalArgumentException::class.java) { parseAnalyticsPeriod(TravelAnalyticsPeriodRequest(from = "2024-02-29")) }
    }

    @Test
    fun `cursor identifies exact tie position and rejects stale preferences or another account`() {
        val user = UUID.randomUUID()
        fun row(id: String) = AnalyticsEntityItem(id, AnalyticsKind.COUNTRY, AnalyticsStatus.NEW, 1, false,
            null, LocalDate(2024, 3, 10), LocalDate(2024, 3, 10), null, null)
        val rows = listOf(row("00000000-0000-4000-8000-000000000001"), row("00000000-0000-4000-8000-000000000002"))
        val period = AnalyticsPeriod.Year(2024)
        fun scope(owner: UUID = user, preferences: String = "v1", kind: AnalyticsItemKind = AnalyticsItemKind.COUNTRY) =
            analyticsCursorScope(owner, period, kind, AnalyticsStatus.ALL, preferences)
        val cursor = encodeAnalyticsCursor(rows[0], scope())
        assertEquals(1, analyticsPageStart(rows, cursor, scope()))
        assertThrows(IllegalArgumentException::class.java) { analyticsPageStart(rows, cursor, scope(UUID.randomUUID())) }
        assertThrows(IllegalArgumentException::class.java) { analyticsPageStart(rows, cursor, scope(preferences = "v2")) }
        assertThrows(IllegalArgumentException::class.java) { analyticsPageStart(rows, cursor, scope(kind = AnalyticsItemKind.CITY)) }
        assertThrows(ResponseStatusException::class.java) { analyticsPageStart(rows.drop(1), cursor, scope()) }
    }
}
