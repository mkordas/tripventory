package io.tripventory.shared.domain.footprint

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FootprintEvidenceSelectorTest {
    private val italy = GeoNode("country-it", GeoType.TERRITORIAL_UNIT, countsAsCountry = true)
    private val rome = GeoNode("city-rome", GeoType.CITY, territorialUnitIds = listOf("country-it"))
    private val colosseum = GeoNode("sight-colosseum", GeoType.ATTRACTION, withinCityId = "city-rome", territorialUnitIds = listOf("country-it"))
    private val fco = GeoNode("airport-fco", GeoType.AIRPORT, territorialUnitIds = listOf("country-it"))
    private val waw = GeoNode("airport-waw", GeoType.AIRPORT, territorialUnitIds = listOf("country-pl"))
    private val poland = GeoNode("country-pl", GeoType.TERRITORIAL_UNIT, countsAsCountry = true)
    private val nodes = listOf(italy, rome, colosseum, fco, waw, poland).associateBy { it.id }

    @Test
    fun `propagated edges retain originating source kind and deterministic order picks by kind then stable ID`() {
        val tripStop = TripStopFact("stop-2", "city-rome", occurredOn = LocalDate(2025, 4, 2))
        val visitB = DirectVisitFact("visit-b", "sight-colosseum", occurredOn = LocalDate(2025, 5, 1))
        val visitA = DirectVisitFact("visit-a", "sight-colosseum", occurredOn = LocalDate(2025, 5, 1))
        val flight = FlightSegmentFact(
            id = "flight-1",
            departureAirportId = "airport-waw",
            arrivalAirportId = "airport-fco",
            precision = FlightPrecision.DATE_ONLY,
            departLocalDate = LocalDate(2025, 3, 10),
            arriveLocalDate = LocalDate(2025, 3, 10),
        )
        val result = FootprintPolicy.evaluate(listOf(flight), listOf(tripStop), listOf(visitB, visitA), nodes)

        val (primary, others) = FootprintEvidenceSelector.select(result, "country-it")
        assertNotNull(primary)
        // DIRECT_VISIT comes before TRIP_STOP and FLIGHT; visit-a comes before visit-b deterministically.
        assertEquals(EvidenceSourceKind.DIRECT_VISIT, primary.sourceKind)
        assertEquals("visit-a", primary.sourceId)
        assertEquals(listOf("sight-colosseum", "country-it"), primary.path)
        assertEquals(
            listOf(
                EvidenceSourceKind.DIRECT_VISIT to "visit-b",
                EvidenceSourceKind.TRIP_STOP to "stop-2",
                EvidenceSourceKind.FLIGHT to "flight-1",
            ),
            others.map { it.sourceKind to it.sourceId }
        )
    }

    @Test
    fun `deleting the primary visit retains the alternate independent visit as sufficient credit`() {
        val visitA = DirectVisitFact("visit-a", "sight-colosseum", occurredOn = LocalDate(2025, 5, 1))
        val visitB = DirectVisitFact("visit-b", "sight-colosseum", occurredOn = LocalDate(2025, 6, 1))

        val before = FootprintPolicy.evaluate(emptyList(), emptyList(), listOf(visitA, visitB), nodes)
        val (primaryBefore, othersBefore) = FootprintEvidenceSelector.select(before, "sight-colosseum")
        assertEquals("visit-a", primaryBefore?.sourceId)
        assertEquals(listOf("visit-b"), othersBefore.map { it.sourceId })

        val afterDelete = FootprintPolicy.evaluate(emptyList(), emptyList(), listOf(visitB), nodes)
        val (primaryAfter, othersAfter) = FootprintEvidenceSelector.select(afterDelete, "sight-colosseum")
        assertEquals("visit-b", primaryAfter?.sourceId)
        assertTrue(othersAfter.isEmpty())
    }

    @Test
    fun `airport endpoint evidence keys are segment ID and role`() {
        val flight = FlightSegmentFact(
            id = "flight-1",
            departureAirportId = "airport-waw",
            arrivalAirportId = "airport-fco",
            precision = FlightPrecision.DATE_ONLY,
            departLocalDate = LocalDate(2025, 3, 10),
            arriveLocalDate = LocalDate(2025, 3, 10),
        )
        val groundVisit = DirectVisitFact("visit-fco", "airport-fco", occurredOn = LocalDate(2025, 3, 11))
        val result = FootprintPolicy.evaluate(listOf(flight), emptyList(), listOf(groundVisit), nodes)

        val (fcoPrimary, fcoOthers) = FootprintEvidenceSelector.select(result, "airport-fco")
        assertNotNull(fcoPrimary)
        assertEquals(EvidenceSourceKind.DIRECT_VISIT, fcoPrimary.sourceKind)
        assertEquals(AirportEvidenceRole.GROUND_VISIT, fcoPrimary.airportRole)
        assertEquals(listOf("FLIGHT:flight-1:ARRIVAL_STAY"), fcoOthers.map { it.sourceKey })

        val (wawPrimary, _) = FootprintEvidenceSelector.select(result, "airport-waw")
        assertNotNull(wawPrimary)
        assertEquals("FLIGHT:flight-1:DEPARTURE", wawPrimary.sourceKey)
    }

    @Test
    fun `attraction achievement confirmation supplies parent credit and uncollected entity returns null`() {
        val achievement = AchievementVisitFact("ach-1", "sight-colosseum", LocalDate(2025, 7, 4), "arena-floor")
        val result = FootprintPolicy.evaluate(emptyList(), emptyList(), emptyList(), nodes, achievements = listOf(achievement))

        val (primary, others) = FootprintEvidenceSelector.select(result, "sight-colosseum")
        assertNotNull(primary)
        assertEquals(EvidenceSourceKind.ATTRACTION_ACHIEVEMENT, primary.sourceKind)
        assertEquals("ach-1", primary.sourceId)
        assertTrue(others.isEmpty())

        assertNull(FootprintEvidenceSelector.select(result, "city-rome").first)
    }
}
