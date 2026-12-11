package io.tripventory.imports.application

import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.flight.FlownAircraft
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImportRevealServiceTest {
    private val manifest: AchievementManifest = AchievementManifest.parse(
        requireNotNull(javaClass.classLoader.getResource("catalogue/achievements.json")).readText()
    )
    private val aircraftTypes = AircraftTypeService()

    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val batchId = UUID.fromString("22222222-2222-4222-8222-222222222222")

    @Test
    fun `computes newly unlocked countries, excluded short-transit hubs, rare and vaulted airports, fleet, world sets, and trophies`() {
        val cPl = "c-pl"; val cDe = "c-de"; val cAe = "c-ae"; val cJp = "c-jp"
        val cBt = "c-bt"; val cFr = "c-fr"; val cHk = "c-hk"

        val aWaw = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val aFra = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val aDxb = UUID.fromString("00000000-0000-4000-8000-000000000003")
        val aNrt = UUID.fromString("00000000-0000-4000-8000-000000000004")
        val aPbh = UUID.fromString("00000000-0000-4000-8000-000000000005")
        val aCdg = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val aKaitak = UUID.fromString("00000000-0000-4000-8000-000000000007")

        val nodes = mapOf(
            cPl to GeoNode(cPl, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cDe to GeoNode(cDe, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cAe to GeoNode(cAe, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cJp to GeoNode(cJp, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cBt to GeoNode(cBt, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cFr to GeoNode(cFr, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cHk to GeoNode(cHk, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            aWaw.toString() to GeoNode(aWaw.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cPl)),
            aFra.toString() to GeoNode(aFra.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cDe)),
            aDxb.toString() to GeoNode(aDxb.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cAe)),
            aNrt.toString() to GeoNode(aNrt.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cJp)),
            aPbh.toString() to GeoNode(aPbh.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cBt)),
            aCdg.toString() to GeoNode(aCdg.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cFr)),
            aKaitak.toString() to GeoNode(aKaitak.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cHk)),
        )

        // Pre-existing: user already visited PL, DE, FR (3 UN countries).
        val preFlights = listOf(
            FlightSegmentFact("pre-1", aWaw.toString(), aFra.toString(), FlightPrecision.DATE_ONLY, LocalDate(2022, 1, 10), LocalDate(2022, 1, 10)),
            FlightSegmentFact("pre-2", aFra.toString(), aCdg.toString(), FlightPrecision.DATE_ONLY, LocalDate(2022, 2, 10), LocalDate(2022, 2, 10)),
            FlightSegmentFact("pre-3", aCdg.toString(), aWaw.toString(), FlightPrecision.DATE_ONLY, LocalDate(2022, 3, 10), LocalDate(2022, 3, 10)),
        )

        // Batch imports:
        // 1) WAW -> DXB (arr 10:00 UTC) + DXB -> NRT (dep 12:00 UTC): 2h layover at DXB => DXB is short-transit (UAE excluded), JP unlocked!
        // 2) NRT -> PBH (Paro, Bhutan: EPIC/LEGENDARY + HIGH_ELEVATION): BT unlocked => reaches 5 UN countries (UN-193 COMMON trophy)!
        // 3) PBH -> Kai Tak (VAULTED historic airport) flown on Concorde (CONC -> MYTHIC aircraft): HK unlocked + VAULTED airport!
        val h10 = 1_700_000_000_000L
        val h12 = h10 + 2 * 3_600_000L
        val batchFlights = listOf(
            BatchFlightFact(
                FlightSegmentFact("b-1", aWaw.toString(), aDxb.toString(), FlightPrecision.TIMED, LocalDate(2024, 5, 1), LocalDate(2024, 5, 1), h10 - 6 * 3_600_000L, h10),
                aircraftTypeCode = "B77W"
            ),
            BatchFlightFact(
                FlightSegmentFact("b-2", aDxb.toString(), aNrt.toString(), FlightPrecision.TIMED, LocalDate(2024, 5, 1), LocalDate(2024, 5, 1), h12, h12 + 9 * 3_600_000L),
                aircraftTypeCode = "A388"
            ),
            BatchFlightFact(
                FlightSegmentFact("b-3", aNrt.toString(), aPbh.toString(), FlightPrecision.DATE_ONLY, LocalDate(2024, 5, 5), LocalDate(2024, 5, 5)),
                aircraftTypeCode = "A319"
            ),
            BatchFlightFact(
                FlightSegmentFact("b-4", aPbh.toString(), aKaitak.toString(), FlightPrecision.DATE_ONLY, LocalDate(1997, 6, 1), LocalDate(1997, 6, 1)),
                aircraftTypeCode = "CONC"
            ),
        )

        val countries = mapOf(
            cPl to RevealCountryMeta(cPl, "Poland", "PL", "POL", "PL", "🇵🇱", "pl", setOf("UN_MEMBER_STATE")),
            cDe to RevealCountryMeta(cDe, "Germany", "DE", "DEU", "DE", "🇩🇪", "de", setOf("UN_MEMBER_STATE")),
            cFr to RevealCountryMeta(cFr, "France", "FR", "FRA", "FR", "🇫🇷", "fr", setOf("UN_MEMBER_STATE")),
            cAe to RevealCountryMeta(cAe, "United Arab Emirates", "AE", "ARE", "AE", "🇦🇪", "ae", setOf("UN_MEMBER_STATE")),
            cJp to RevealCountryMeta(cJp, "Japan", "JP", "JPN", "JP", "🇯🇵", "jp", setOf("UN_MEMBER_STATE")),
            cBt to RevealCountryMeta(cBt, "Bhutan", "BT", "BTN", "BT", "🇧🇹", "bt", setOf("UN_MEMBER_STATE")),
            cHk to RevealCountryMeta(cHk, "Hong Kong", "HK", "HKG", "HK", "🇭🇰", "hk", setOf("SPECIAL_ADMIN_REGION")),
        )

        val airports = mapOf(
            aWaw.toString() to airport(aWaw, "WAW", "Warsaw Chopin", "Warsaw", "Poland", annualPassengers = 18_000_000),
            aFra.toString() to airport(aFra, "FRA", "Frankfurt", "Frankfurt", "Germany", annualPassengers = 60_000_000),
            aCdg.toString() to airport(aCdg, "CDG", "Paris Charles de Gaulle", "Paris", "France", annualPassengers = 67_000_000),
            aDxb.toString() to airport(aDxb, "DXB", "Dubai International", "Dubai", "United Arab Emirates", annualPassengers = 87_000_000),
            aNrt.toString() to airport(aNrt, "NRT", "Narita International", "Tokyo", "Japan", annualPassengers = 35_000_000),
            aPbh.toString() to airport(
                aPbh, "PBH", "Paro International", "Paro", "Bhutan",
                annualPassengers = 350_000, elevationMeters = 2_450, specialApproachCode = "VALLEY_VISUAL"
            ),
            aKaitak.toString() to airport(
                aKaitak, "HKG", "Kai Tak Airport", "Hong Kong", "Hong Kong",
                lifecycleStatus = "CLOSED", vaultedHistoricTier = "LEGENDARY"
            )
        )

        val worldSets = listOf(
            SystemSetSnapshot(
                collectionId = "set-iconic",
                systemCode = "ICONIC_AIRPORTS",
                name = "Iconic Airports",
                nameKey = null,
                memberIds = setOf(aFra.toString(), aPbh.toString(), aKaitak.toString())
            ),
            SystemSetSnapshot(
                collectionId = "set-unchanged",
                systemCode = "UNCHANGED_SET",
                name = "Unchanged Set",
                nameKey = null,
                memberIds = setOf(aWaw.toString())
            )
        )

        val service = ImportRevealService(
            footprintRepository = FakeFootprintRepo(UserFootprintFacts(preFlights, emptyList(), emptyList(), 360), nodes),
            revealRepository = FakeRevealRepo(batchFlights, listOf(FlownAircraft("A319", null)), countries, airports, worldSets),
            manifest = manifest,
            aircraftTypeService = aircraftTypes
        )

        val reveal = service.reveal(userId, batchId, "en")

        assertEquals(batchId.toString(), reveal.batchId)
        assertEquals(4, reveal.importedFlightsCount)
        assertTrue(reveal.hasAnyHighlights)

        // Countries: JP, BT, HK unlocked; AE excluded due to 2h short transit at DXB.
        assertEquals(setOf("JP", "BT", "HK"), reveal.newlyUnlockedCountries.mapNotNull { it.isoAlpha2 }.toSet())
        assertEquals(listOf("DXB"), reveal.excludedTransitHubs.mapNotNull { it.iataCode })
        assertEquals("United Arab Emirates", reveal.excludedTransitHubs.single().countryName)

        // Airports: 4 new airports (DXB, NRT, PBH, Kai Tak), with Kai Tak (VAULTED) and PBH (EPIC+ promoted) in rareAirports.
        assertEquals(4, reveal.newlyUnlockedAirportsCount)
        assertEquals(listOf("HKG", "PBH"), reveal.rareAirports.mapNotNull { it.iataCode })
        assertTrue(reveal.rareAirports.first().vaulted)
        assertEquals(RarityTier.LEGENDARY.name, reveal.rareAirports.first().rarityTier)
        assertTrue("HIGH_ELEVATION" in reveal.rareAirports[1].traits)

        // Fleet highlights: CONC (MYTHIC, new), A388 (RARE, new), B77W (new); A319 was pre-existing and COMMON so omitted.
        assertTrue(reveal.fleetHighlights.any { it.typeCode == "CONC" && it.rarityTier == RarityTier.MYTHIC.name && it.isNewType })
        assertTrue(reveal.fleetHighlights.none { it.typeCode == "A319" })

        // Populated World Sets: Iconic Airports went 1 -> 3 (+2); Unchanged Set omitted.
        assertEquals(1, reveal.populatedWorldSets.size)
        val set = reveal.populatedWorldSets.single()
        assertEquals(1, set.beforeCount)
        assertEquals(3, set.afterCount)
        assertEquals(2, set.delta)

        // Retroactively unlocked trophies: UN-193 reached 5 (COMMON = +25 TP) and ISO-249 / VAULTED / etc.
        assertTrue(reveal.unlockedTrophies.any { it.familyId == "un193" && it.tier == RarityTier.COMMON.name && it.trophyBonusTp == 25 })
        assertTrue(reveal.tpAfter > reveal.tpBefore)
        assertEquals(reveal.tpAfter - reveal.tpBefore, reveal.tpDelta)
        assertTrue(reveal.trophyTpDelta >= 25)
        assertTrue(reveal.entityTpDelta > 0)
    }

    @Test
    fun `returns empty delta when imported flights add no new countries, airports, sets, or trophies`() {
        val cPl = "c-pl"; val cDe = "c-de"
        val aWaw = UUID.fromString("00000000-0000-4000-8000-000000000011")
        val aFra = UUID.fromString("00000000-0000-4000-8000-000000000012")
        val nodes = mapOf(
            cPl to GeoNode(cPl, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            cDe to GeoNode(cDe, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            aWaw.toString() to GeoNode(aWaw.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cPl)),
            aFra.toString() to GeoNode(aFra.toString(), GeoType.AIRPORT, territorialUnitIds = listOf(cDe)),
        )
        val pre = listOf(FlightSegmentFact("pre-1", aWaw.toString(), aFra.toString(), FlightPrecision.DATE_ONLY, LocalDate(2023, 1, 1), LocalDate(2023, 1, 1)))
        val batch = listOf(BatchFlightFact(FlightSegmentFact("b-1", aWaw.toString(), aFra.toString(), FlightPrecision.DATE_ONLY, LocalDate(2024, 1, 1), LocalDate(2024, 1, 1))))

        val service = ImportRevealService(
            footprintRepository = FakeFootprintRepo(UserFootprintFacts(pre, emptyList(), emptyList(), 360), nodes),
            revealRepository = FakeRevealRepo(
                batchFlights = batch,
                preAircraft = emptyList(),
                countries = mapOf(
                    cPl to RevealCountryMeta(cPl, "Poland", "PL", "POL", "PL", "🇵🇱", "pl", setOf("UN_MEMBER_STATE")),
                    cDe to RevealCountryMeta(cDe, "Germany", "DE", "DEU", "DE", "🇩🇪", "de", setOf("UN_MEMBER_STATE"))
                ),
                airports = mapOf(
                    aWaw.toString() to airport(aWaw, "WAW", "Warsaw Chopin", "Warsaw", "Poland", annualPassengers = 18_000_000),
                    aFra.toString() to airport(aFra, "FRA", "Frankfurt", "Frankfurt", "Germany", annualPassengers = 60_000_000)
                ),
                sets = emptyList()
            ),
            manifest = manifest,
            aircraftTypeService = aircraftTypes
        )

        val reveal = service.reveal(userId, batchId, "en")

        assertEquals(1, reveal.importedFlightsCount)
        assertFalse(reveal.hasAnyHighlights)
        assertTrue(reveal.newlyUnlockedCountries.isEmpty())
        assertTrue(reveal.excludedTransitHubs.isEmpty())
        assertEquals(0, reveal.newlyUnlockedAirportsCount)
        assertTrue(reveal.rareAirports.isEmpty())
        assertTrue(reveal.unlockedTrophies.isEmpty())
        assertEquals(0, reveal.tpDelta)
    }

    private fun airport(
        id: UUID,
        iata: String,
        name: String,
        city: String,
        country: String,
        lifecycleStatus: String = "ACTIVE",
        annualPassengers: Long? = null,
        elevationMeters: Int? = null,
        specialApproachCode: String? = null,
        vaultedHistoricTier: String? = null
    ) = Airport(
        geoEntityId = id,
        iataCode = iata,
        icaoCode = null,
        name = name,
        cityName = city,
        countryName = country,
        latitude = null,
        longitude = null,
        lifecycleStatus = lifecycleStatus,
        timeZoneId = "UTC",
        annualPassengers = annualPassengers,
        scheduledService = lifecycleStatus == "ACTIVE",
        elevationMeters = elevationMeters,
        specialApproachCode = specialApproachCode,
        vaultedHistoricTier = vaultedHistoricTier
    )

    private class FakeFootprintRepo(
        private val facts: UserFootprintFacts,
        private val nodes: Map<String, GeoNode>
    ) : UserFootprintRepository {
        override fun loadFacts(userId: UUID) = facts
        override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) = NonFlightFootprintFacts(
            facts.stops, facts.visits, airportIds ?: facts.flights.flatMap { listOf(it.departureAirportId, it.arrivalAirportId) }.toSet()
        )
        override fun loadNodes(userId: UUID, entityIds: Set<String>) = nodes
        override fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel> = emptyMap()
    }

    private class FakeRevealRepo(
        private val batchFlights: List<BatchFlightFact>,
        private val preAircraft: List<FlownAircraft>,
        private val countries: Map<String, RevealCountryMeta>,
        private val airports: Map<String, Airport>,
        private val sets: List<SystemSetSnapshot>
    ) : ImportRevealRepository {
        override fun loadBatchFlights(userId: UUID, batchId: UUID) = batchFlights
        override fun loadPreExistingAircraft(userId: UUID, excludeActivityIds: Set<String>) = preAircraft
        override fun loadCountryMeta(geoEntityIds: Set<String>, languageTag: String) = countries.filterKeys { it in geoEntityIds }
        override fun loadAirports(geoEntityIds: Set<String>, languageTag: String) = airports.filterKeys { it in geoEntityIds }
        override fun loadSystemSets() = sets
    }
}
