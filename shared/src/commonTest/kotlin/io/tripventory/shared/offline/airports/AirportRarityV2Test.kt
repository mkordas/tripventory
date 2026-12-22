package io.tripventory.shared.offline.airports

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportRarityV2Test {
    private fun inputs(
        pax: Long? = 100_000,
        status: String = "ACTIVE",
        scheduled: Boolean? = true,
        hub: Boolean? = false,
        elevation: Int? = null,
        runway: Int? = null,
        surface: String? = null,
        approach: String? = null,
        vault: RarityTier? = null
    ) = AirportRarityInputs(status, pax, scheduled, hub, elevation, runway, surface, approach, vault)

    @Test
    fun `passenger base alone matches v1`() {
        val a = AirportRarityV2.assess(inputs(pax = 100_000))
        assertEquals(RarityTier.EPIC, a.tier)
        assertEquals(AirportRarityExplanation.PASSENGER_BASE, a.explanationCode)
        assertFalse(a.isVaulted)
    }

    @Test
    fun `general aviation is gated out but unknown scheduled service is not`() {
        val ga = AirportRarityV2.assess(inputs(scheduled = false))
        assertNull(ga.tier)
        assertEquals(AirportRarityExplanation.NOT_COMMERCIAL, ga.explanationCode)
        assertEquals(RarityTier.EPIC, AirportRarityV2.assess(inputs(scheduled = null)).tier)
    }

    @Test
    fun `no passenger figure means no tier`() {
        val a = AirportRarityV2.assess(inputs(pax = null))
        assertNull(a.tier)
        assertEquals(AirportRarityExplanation.NO_PASSENGER_FIGURE, a.explanationCode)
    }

    @Test
    fun `reported zero has no tier but is distinct from unknown`() {
        val zero = AirportRarityV2.assess(inputs(pax = 0, scheduled = null, elevation = 3_000))
        assertNull(zero.tier)
        assertEquals(AirportRarityExplanation.ZERO_PASSENGERS, zero.explanationCode)
        assertEquals(AirportRarityExplanation.NO_PASSENGER_FIGURE, AirportRarityV2.assess(inputs(pax = null)).explanationCode)
    }

    @Test
    fun `hub cap lifts a tiny airport near a hub to RARE but never lowers a common one`() {
        val tiny = AirportRarityV2.assess(inputs(pax = 5_000, hub = true))
        assertEquals(RarityTier.RARE, tiny.tier)
        assertEquals(AirportRarityExplanation.HUB_CAPPED, tiny.explanationCode)
        assertEquals(RarityTier.UNCOMMON, AirportRarityV2.assess(inputs(pax = 2_000_000, hub = true)).tier)
        assertEquals(RarityTier.RARE, AirportRarityV2.assess(inputs(pax = 250_000, hub = true)).tier)
        assertEquals(RarityTier.MYTHIC, AirportRarityV2.assess(inputs(pax = 5_000, hub = null)).tier, "unknown proximity never caps")
    }

    @Test
    fun `extremity promotes one tier after the cap and stops at Mythic`() {
        val high = AirportRarityV2.assess(inputs(pax = 100_000, elevation = 3_000))
        assertEquals(RarityTier.LEGENDARY, high.tier)
        assertEquals(setOf(AviationTrait.HIGH_ELEVATION), high.traits)
        assertEquals(AirportRarityExplanation.EXTREMITY_PROMOTED, high.explanationCode)

        val both = AirportRarityV2.assess(inputs(pax = 5_000, hub = true, runway = 600))
        assertEquals(RarityTier.EPIC, both.tier)
        assertEquals(AirportRarityExplanation.HUB_CAPPED_EXTREMITY_PROMOTED, both.explanationCode)

        assertEquals(RarityTier.MYTHIC, AirportRarityV2.assess(inputs(pax = 5_000, surface = "WATER")).tier)
    }

    @Test
    fun `special approach is a trait but never promotes`() {
        val a = AirportRarityV2.assess(inputs(pax = 100_000, approach = "STEEP"))
        assertEquals(RarityTier.EPIC, a.tier)
        assertEquals(setOf(AviationTrait.SPECIAL_APPROACH), a.traits)
    }

    @Test
    fun `trait thresholds are inclusive`() {
        assertTrue(AviationTrait.HIGH_ELEVATION in AirportRarityV2.traitsOf(inputs(elevation = 2_400)))
        assertTrue(AirportRarityV2.traitsOf(inputs(elevation = 2_399)).isEmpty())
        assertTrue(AviationTrait.SHORT_RUNWAY in AirportRarityV2.traitsOf(inputs(runway = 1_000)))
        assertTrue(AirportRarityV2.traitsOf(inputs(runway = 1_001)).isEmpty())
    }

    @Test
    fun `closed commercial icon is vaulted with its historic tier and ignores stale traffic`() {
        val a = AirportRarityV2.assess(inputs(status = "CLOSED", pax = 3_000, vault = RarityTier.LEGENDARY, scheduled = false))
        assertEquals(RarityTier.LEGENDARY, a.tier)
        assertTrue(a.isVaulted)
        assertEquals(AirportRarityExplanation.VAULTED_HISTORIC, a.explanationCode)
    }

    @Test
    fun `closed airport without a vault entry, or a vault tier on an active one, gets nothing special`() {
        val closed = AirportRarityV2.assess(inputs(status = "CLOSED"))
        assertNull(closed.tier)
        assertEquals(AirportRarityExplanation.CLOSED_NOT_VAULTED, closed.explanationCode)
        val active = AirportRarityV2.assess(inputs(vault = RarityTier.MYTHIC))
        assertFalse(active.isVaulted)
        assertEquals(RarityTier.EPIC, active.tier)
    }

    private fun enplanements(count: Long?, pax: Long? = null) =
        AirportRarityInputs(lifecycleStatus = "ACTIVE", annualPassengers = pax, scheduledService = true, annualEnplanements = count)

    @Test
    fun `a verified total passenger count wins over enplanements and is not estimated`() {
        val withBoth = AirportRarityV2.assess(enplanements(count = 1_000_000, pax = 100_000))
        assertEquals(AirportRarityV2.assess(inputs(pax = 100_000)).tier, withBoth.tier)
        assertFalse(withBoth.passengerFigureEstimated)
    }

    @Test
    fun `enplanements alone give an explicit two-times estimate that is flagged as estimated`() {
        // 60,000 boardings is about 120,000 passengers: the same tier as a verified 120,000 total, but flagged.
        val estimate = AirportRarityV2.assess(enplanements(count = 60_000))
        assertEquals(AirportRarityV2.assess(inputs(pax = 120_000)).tier, estimate.tier)
        assertTrue(estimate.passengerFigureEstimated)
    }

    @Test
    fun `verified enplanements prove commercial service for an airport OurAirports marks unscheduled`() {
        // The FAA commercial-service count outranks OurAirports' scheduled_service=no flag; the tier is still an estimate.
        val unscheduled = enplanements(count = 60_000).copy(scheduledService = false)
        val estimate = AirportRarityV2.assess(unscheduled)
        assertEquals(AirportRarityV2.assess(inputs(pax = 120_000)).tier, estimate.tier)
        assertEquals(AirportRarityExplanation.ESTIMATED_PASSENGER_BASE, estimate.explanationCode)
        assertTrue(estimate.passengerFigureEstimated)
        // No enplanement figure: the unscheduled field stays general aviation.
        assertEquals(AirportRarityExplanation.NOT_COMMERCIAL,
            AirportRarityV2.assess(unscheduled.copy(annualEnplanements = null)).explanationCode)
        // A reported zero boarding count is not evidence of commercial service.
        assertEquals(AirportRarityExplanation.NOT_COMMERCIAL,
            AirportRarityV2.assess(unscheduled.copy(annualEnplanements = 0)).explanationCode)
    }

    @Test
    fun `an estimate keeps its disclosure and any hub cap or extremity promotion`() {
        // The estimate is never hidden: cap and promotion reasons are kept in the estimate's own codes.
        val base = enplanements(count = 2_500)
        assertEquals(AirportRarityExplanation.ESTIMATED_PASSENGER_BASE, AirportRarityV2.assess(base).explanationCode)
        assertEquals(AirportRarityExplanation.ESTIMATED_HUB_CAPPED,
            AirportRarityV2.assess(base.copy(within150kmMajorHub = true)).explanationCode)
        // Promotion needs a tier below Mythic, so the promotion cases use a larger estimate.
        val large = enplanements(count = 60_000)
        assertEquals(AirportRarityExplanation.ESTIMATED_EXTREMITY_PROMOTED,
            AirportRarityV2.assess(large.copy(elevationMeters = 3_000)).explanationCode)
        val both = AirportRarityV2.assess(large.copy(within150kmMajorHub = true, elevationMeters = 3_000))
        assertEquals(AirportRarityExplanation.ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED, both.explanationCode)
        assertTrue(both.passengerFigureEstimated)
        // Verified totals keep the verified codes.
        assertEquals(AirportRarityExplanation.PASSENGER_BASE, AirportRarityV2.assess(inputs(pax = 120_000)).explanationCode)
    }

    @Test
    fun `a reported zero enplanement count is a zero, not missing data`() {
        val zero = AirportRarityV2.assess(enplanements(count = 0))
        assertEquals(AirportRarityExplanation.ZERO_PASSENGERS, zero.explanationCode)
        assertNull(zero.tier)
    }

    @Test
    fun `missing passenger data and missing enplanements stay unknown and never estimated`() {
        val unknown = AirportRarityV2.assess(enplanements(count = null))
        assertEquals(AirportRarityExplanation.NO_PASSENGER_FIGURE, unknown.explanationCode)
        assertFalse(unknown.passengerFigureEstimated)
    }
}
