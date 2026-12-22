package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.aviation.application.DesignatedFlight
import io.tripventory.aviation.application.LivePreviewFlightSelection
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFailsWith

class AeroDataBoxLivePreviewBoundaryTest {
    private val one = LivePreviewFlightSelection.exactly(DesignatedFlight(
        UUID.randomUUID(), "TV802", "KRK", "FRA",
        OffsetDateTime.parse("2026-12-22T22:10+01:00"), OffsetDateTime.parse("2026-12-23T00:40+01:00")
    ))

    private fun preview() = AeroDataBoxProperties().apply {
        journeyBudgetScope = "preview"
        journeyOnly = true
        quotaRequests = 1
        journeyDailyRequests = 1
        quotaWindow = Duration.ofDays(31)
    }

    @Test
    fun `preview cannot start with two requests short window arbitrary scope missing designation or wrong profile`() {
        validateLivePreviewBoundary(preview(), one, localProfile = true)
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview().apply { quotaRequests = 2 }, one, true) }
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview().apply { journeyDailyRequests = 2 }, one, true) }
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview().apply { quotaWindow = Duration.ofSeconds(1) }, one, true) }
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview().apply { journeyBudgetScope = "other" }, one, true) }
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview().apply { journeyOnly = false }, one, true) }
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview(), LivePreviewFlightSelection.unrestricted(), true) }
        assertFailsWith<IllegalArgumentException> { validateLivePreviewBoundary(preview(), one, localProfile = false) }
    }

    @Test
    fun `ordinary local quota keeps its independent two per day allowance`() {
        validateLivePreviewBoundary(preview().apply {
            journeyBudgetScope = "local"
            journeyDailyRequests = 2
        }, LivePreviewFlightSelection.unrestricted(), localProfile = true)
    }
}
