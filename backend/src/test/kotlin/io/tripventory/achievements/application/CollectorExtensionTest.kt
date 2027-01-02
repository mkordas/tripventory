package io.tripventory.achievements.application

import io.tripventory.countries.application.CountryMemberFact
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class CollectorExtensionTest {
    private val manifest = AchievementManifest.parse(checkNotNull(javaClass.classLoader
        .getResourceAsStream("catalogue/achievements.json")).bufferedReader().use { it.readText() })

    @Test
    fun `distance uses actual measured unique flights and unlocks without fake kilometre member IDs`() {
        val engine = AviationCollectorMembership(emptyList(), emptyList())
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        fun event(id: String, km: Double?, actual: Boolean = true) =
            CompletedFlightFact(a, b, null, segmentId = id, distanceKm = km, actualEndpointKnown = actual)
        val f = event("one", 12499.6)
        val g = event("two", 12500.5)
        val inputs = AchievementInputs(completedFlightFacts = listOf(f, f, g, event("unknown", null), event("diversion", 50000.0, false)))
        val members = engine.resolve(inputs)
        assertEquals(setOf("one", "two"), members.getValue(AviationCollectorMembership.DISTANCE_SET))
        assertEquals(25000, engine.measuredCounts(inputs).getValue(AviationCollectorMembership.DISTANCE_SET))
        val progress = AchievementEvaluator.evaluate(manifest, members, engine.measuredCounts(inputs)).single { it.familyId == "flight_distance" }
        assertEquals(listOf(RarityTier.COMMON), progress.unlocked)
        val corrected = inputs.copy(completedFlightFacts = listOf(f))
        assertTrue(AchievementEvaluator.evaluate(manifest, engine.resolve(corrected), engine.measuredCounts(corrected))
            .single { it.familyId == "flight_distance" }.unlocked.isEmpty())
        val missing = AchievementInputs(completedFlightFacts = listOf(event("unknown", null)))
        assertFalse(AviationCollectorMembership.DISTANCE_SET in engine.resolve(missing))
        assertTrue(engine.measuredCounts(missing).isEmpty())
    }

    @Test
    fun `best single first-discovery year excludes repeats undated history and non UN territories`() {
        val ids = List(8) { UUID.randomUUID() }
        val members = ids.mapIndexed { i, id ->
            CountryMemberFact(id, listOf(if (i == 7) "ISO_3166_1_ENTITY" else "UN_MEMBER_STATE"), null)
        }
        val years = mapOf(ids[0] to setOf(2024, 2025), ids[1] to setOf(2024), ids[2] to setOf(2024),
            ids[3] to setOf(2025), ids[4] to setOf(2025), ids[5] to setOf(2025),
            ids[6] to setOf(null, 2025), ids[7] to setOf(2025))
        val best = AnnualDiscoveryMembership.bestYear(members, years)!!
        assertEquals(2024, best.year) // deterministic tie; repeat 2025 is not a discovery.
        assertEquals(ids.take(3).map { it.toString() }.toSet(), best.countryIds)
        assertFalse(AnnualDiscoveryMembership.SET_ID in AnnualDiscoveryMembership.resolve(members, null))
        assertEquals(2025, AnnualDiscoveryMembership.bestYear(members, years - ids[0])!!.year)
    }

    @Test
    fun `each additional curated metro has two distinct gateways and counts only once`() {
        val additions = mapOf(
            "paris" to listOf("LFPG:CDG", "LFPO:ORY"),
            "istanbul" to listOf("LTFM:IST", "LTFJ:SAW"),
            "bangkok" to listOf("VTBS:BKK", "VTBD:DMK"),
            "buenos_aires" to listOf("SAEZ:EZE", "SABE:AEP"),
            "seoul" to listOf("RKSI:ICN", "RKSS:GMP"),
            "shanghai" to listOf("ZSPD:PVG", "ZSSS:SHA"),
            "beijing" to listOf("ZBAA:PEK", "ZBAD:PKX"),
            "osaka" to listOf("RJBB:KIX", "RJOO:ITM"),
            "washington" to listOf("KIAD:IAD", "KDCA:DCA"),
            "chicago" to listOf("KORD:ORD", "KMDW:MDW"),
            "stockholm" to listOf("ESSA:ARN", "ESSB:BMA"),
            "dubai" to listOf("OMDB:DXB", "OMDW:DWC"),
        )
        val editions = AirportCollectorEditions.load()
        for ((metro, codes) in additions) {
            val first = UUID.randomUUID().toString()
            val second = UUID.randomUUID().toString()
            fun collected(known: Map<String, String>) = editions.resolveCodes(known).getValue(AirportCollectorEditions.METRO_SET)
            assertTrue(collected(mapOf(codes[0] to first)).isEmpty())
            assertTrue(collected(mapOf(codes[0] to first, codes[1] to first)).isEmpty())
            assertTrue(collected(mapOf(codes[0] to first, "ZZZZ:${codes[1].substringAfter(':')}" to second)).isEmpty())
            assertEquals(setOf(metro), collected(mapOf(codes[0] to first, codes[1] to second)))
        }
        val all = additions.values.flatten().associateWith { UUID.randomUUID().toString() }
        assertEquals(additions.keys, editions.resolveCodes(all).getValue(AirportCollectorEditions.METRO_SET))
    }

    @Test
    fun `fixed roster requires every airport and metropolitan group counts once`() {
        val editions = AirportCollectorEditions.load()
        fun airport(icao: String, iata: String) =
            Airport(UUID.randomUUID(), iata, icao, iata, null, null, null, null, "ACTIVE")
        val ams = airport("EHAM","AMS")
        val ein = airport("EHEH","EIN")
        val rtm = airport("EHRD","RTM")
        val mst = airport("EHBK","MST")
        val grq = airport("EHGG","GRQ")
        val hnd = airport("RJTT","HND")
        val nrt = airport("RJAA","NRT")
        val wrongCode = airport("ZZZZ","GRQ")
        val all = listOf(ams, ein, rtm, mst, grq, hnd, nrt, wrongCode)
        fun collect(flown: List<Airport>) = editions.resolve(all, flown.map { it.geoEntityId.toString() }.toSet())
        val partial = collect(listOf(ams, ein, rtm, mst, wrongCode, hnd))
        assertEquals(4, partial.getValue("AIRPORT_COMPLETION_NL").size)
        assertTrue(partial.getValue(AirportCollectorEditions.METRO_SET).isEmpty())
        val full = collect(all)
        assertEquals(5, full.getValue("AIRPORT_COMPLETION_NL").size)
        assertEquals(setOf("tokyo"), full.getValue(AirportCollectorEditions.METRO_SET))
        assertEquals(
            listOf(RarityTier.COMMON, RarityTier.UNCOMMON, RarityTier.RARE, RarityTier.EPIC, RarityTier.LEGENDARY),
            AchievementEvaluator.evaluate(manifest, full).single { it.familyId == "airport_completion_nl" }.unlocked,
        )
        assertEquals(
            listOf(RarityTier.COMMON, RarityTier.UNCOMMON, RarityTier.RARE, RarityTier.EPIC),
            AchievementEvaluator.evaluate(manifest, partial).single { it.familyId == "airport_completion_nl" }.unlocked,
        )
    }
}
