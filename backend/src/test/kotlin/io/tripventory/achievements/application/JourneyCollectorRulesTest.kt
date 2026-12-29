package io.tripventory.achievements.application

import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.achievements.infrastructure.JourneyCollectorMembership
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.TransportArrivalFact
import io.tripventory.sights.application.AttractionAchievementCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class JourneyCollectorRulesTest {
    private val origin = UUID(0, 100)
    private val destination = UUID(0, 101)
    private val countries = setOf(origin.toString(), destination.toString())
    private val empty = FootprintResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptySet(), emptyList())

    private fun leg(i: Int, mode: TravelMode) = TransportArrivalFact("from$i", "to$i", "city-a", "city-b", mode)
    private fun proof(id: String) = Because(BecauseKind.TRIP_STOP, id, emptyList())

    @Test
    fun `three distinct arrival mode families must enter the same territory including actual stay landings`() {
        val arrivals = listOf(leg(1, TravelMode.CAR), leg(2, TravelMode.BUS), leg(3, TravelMode.TRAIN))
        val footprint = empty.copy(
            territorialUnits = mapOf(
                origin.toString() to arrivals.map { proof(it.previousStopId) },
                destination.toString() to arrivals.map { proof(it.stopId) } + proof("flight"),
            ),
            landings = mapOf("flight" to LandingClass.STAY),
            transportArrivals = arrivals,
        )
        val flight = CompletedFlightFact(UUID(0, 1), UUID(0, 2), null, "flight",
            originTerritoryId = origin, destinationTerritoryId = destination,
            originTerritoryIso3 = "POL", destinationTerritoryIso3 = "DEU")
        fun resolve(fp: FootprintResult, flights: List<CompletedFlightFact>) =
            JourneyCollectorRules.manyDoors(fp, flights, countries)

        assertEquals(setOf(destination.toString()), resolve(footprint, listOf(flight, flight)))
        assertTrue(resolve(footprint, emptyList()).isEmpty())
        assertTrue(resolve(footprint, listOf(flight.copy(actualEndpointKnown = false))).isEmpty())
        assertTrue(resolve(footprint.copy(landings = mapOf("flight" to LandingClass.TRANSIT)), listOf(flight)).isEmpty())
        assertTrue(resolve(footprint.copy(transportArrivals = arrivals.dropLast(1)), listOf(flight)).isEmpty())
        // A helicopter transfer between two stops supplies no completed stay landing.
        val helicopter = footprint.copy(landings = emptyMap(), transportArrivals = arrivals.map {
            if (it.mode == TravelMode.BUS) it.copy(mode = TravelMode.HELICOPTER) else it
        })
        assertTrue(resolve(helicopter, emptyList()).isEmpty())
        // An unknown transport must not create a third credited entry mode.
        assertTrue(resolve(footprint.copy(transportArrivals = arrivals.map {
            if (it.mode == TravelMode.TRAIN) it.copy(mode = TravelMode.UNKNOWN) else it
        }), listOf(flight)).isEmpty())
        assertTrue(resolve(footprint.copy(territorialUnits = footprint.territorialUnits +
            (origin.toString() to footprint.territorialUnits.getValue(origin.toString()) + proof("to3"))),
            listOf(flight)).isEmpty())
        assertEquals(setOf(destination.toString()), resolve(
            footprint.copy(transportArrivals = arrivals.map { if (it.mode == TravelMode.BUS) it.copy(mode = TravelMode.FERRY) else it }),
            emptyList(),
        ))
    }

    @Test
    fun `all stages or one full trail confirmation qualify once and generic visits do not`() {
        val stages = (1..4).map { "trail/stage-$it" }.toSet()
        val member = JourneyCollectorRules.ExperienceMember(JourneyCollectorRules.TRAILS, "trail",
            listOf(setOf("trail/full"), stages))
        fun confirmation(slug: String?) = AchievementVisitFact("fact-$slug", "trail", criterionSlug = slug)
        val facts = (1..4).map { confirmation("stage-$it") }
        fun count(vararg facts: AchievementVisitFact) =
            JourneyCollectorRules.experiences(empty.copy(confirmedExperiences = facts.toList()), listOf(member))
                .getValue(JourneyCollectorRules.TRAILS)
        assertTrue(count(confirmation(null), *facts.dropLast(1).toTypedArray()).isEmpty())
        assertEquals(setOf("trail"), count(*facts.toTypedArray()))
        assertEquals(setOf("trail"), count(confirmation("full"), *facts.toTypedArray()))
        assertTrue(count(confirmation("full-v0")).isEmpty())
    }

    @Test
    fun `ferry arrivals require exact directed unambiguous city pair`() {
        val ferry = leg(1, TravelMode.FERRY)
        val pairs = listOf(JourneyCollectorRules.FerryPair(10, 20, "island"))
        val identities = mapOf("city-a" to setOf(10L), "city-b" to setOf(20L))
        fun resolve(arrivals: List<TransportArrivalFact>, ids: Map<String, Set<Long>> = identities) =
            JourneyCollectorRules.ferryIslands(empty.copy(transportArrivals = arrivals), ids, pairs)
        assertEquals(setOf("island"), resolve(listOf(ferry, ferry)))
        assertTrue(resolve(listOf(ferry.copy(mode = TravelMode.CAR))).isEmpty())
        assertTrue(resolve(listOf(ferry.copy(fromCityId = "city-b", toCityId = "city-a"))).isEmpty())
        assertTrue(resolve(listOf(ferry), identities + ("city-a" to setOf(10L, 11L))).isEmpty())
        assertTrue(resolve(listOf(ferry), emptyMap()).isEmpty())
    }

    @Test
    fun `all published roster rows and bounds refer to real canonical catalogue entries`() {
        fun resource(name: String) = checkNotNull(javaClass.classLoader.getResourceAsStream("catalogue/$name"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val sights = CuratedSightCatalogLoader()
        val milestones = AttractionAchievementCatalogLoader(sights, UnescoCatalogLoader())
        val roster = JourneyCollectorMembership.parseRoster(resource("journey-experience-trophies.tsv"),
            sights.allEntries.associate { it.slug to it.geoEntityId.toString() },
            milestones.definitions.mapTo(hashSetOf()) { "${it.parentGeoEntityId}/${it.slug}" })
        assertEquals(mapOf(JourneyCollectorRules.ISLANDS to 10, JourneyCollectorRules.SKY to 4,
            JourneyCollectorRules.TRAILS to 8, JourneyCollectorRules.ROADS to 4),
            roster.groupingBy { it.setId }.eachCount())
        assertEquals(4, JourneyCollectorMembership.parseFerryPairs(resource("journey-ferry-ports.tsv"),
            sights.catalog("WORLD_ISLANDS").entries.associate { it.slug to it.geoEntityId.toString() }).size)
        val types = AircraftTypeService().catalogueEntries().mapTo(hashSetOf()) { it.icao }
        val table = resource("aircraft-seat-bounds.tsv")
        val evidence = AircraftSeatMembership.parseCatalogue(table, types)
        assertEquals(types, evidence.keys)
        val bounds = AircraftSeatMembership.parse(table, types)
        assertEquals(9, bounds["BN2P"])
        assertEquals(20, bounds["DHC6"])
        assertEquals(4, bounds["C172"])
        assertEquals(5, bounds["TBM9"])
        assertEquals(16, bounds["DHC3"])
        assertEquals(50, bounds["E145"])
        assertEquals(21, bounds["JS31"])
        assertEquals(53, bounds.values.count { it < 100 })
        assertEquals(30, bounds.values.count { it < 50 })
        assertEquals(19, bounds.values.count { it < 25 })
        assertEquals(10, bounds.values.count { it < 15 })
        assertEquals(setOf("C172"), bounds.filterValues { it < 5 }.keys)
        assertTrue("A225" !in bounds)
        assertTrue("A388" in bounds)
    }

    @Test
    fun `experience checklists expose canonical parent sight UUID in entityId`() {
        val sights = CuratedSightCatalogLoader()
        val milestones = AttractionAchievementCatalogLoader(sights, UnescoCatalogLoader())
        val membership = JourneyCollectorMembership(org.springframework.jdbc.core.JdbcTemplate(), sights, milestones)
        val resolved = ResolvedMembership(
            collected = mapOf(JourneyCollectorRules.SKY to setOf("aurora")),
            tpEntities = emptyList(),
        )
        val checklists = membership.checklists(resolved, "en")
        val sky = checklists.getValue(JourneyCollectorRules.SKY)
        val aurora = sky.single { it.code == "aurora" }
        assertTrue(aurora.collected)
        assertEquals(sights.allEntries.single { it.slug == "iceland" }.geoEntityId.toString(), aurora.entityId)
        assertTrue(checklists.values.flatten().all { it.entityId != null && runCatching { UUID.fromString(it.entityId) }.isSuccess })
    }
}
