package io.tripventory.geography.application

import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.RegionalPresenceEvaluator
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class RegionalCatalogueTest {
    private val labels = CatalanQuartet.resource("labels")
    private val targets = CatalanQuartet.resource("targets")
    private val review = CatalanQuartet.resource("review")
    private val ad = UUID.nameUUIDFromBytes("TEST:AD".toByteArray())
    private val ids = mutableMapOf<String, String>()
    private val edition = CatalanQuartet.resolve(labels, targets) { entry ->
        val id = entry.expectedId ?: ad
        ids[entry.key] = id.toString()
        listOf(id)
    }
    private val nodes = edition.criteria.flatMap { it.alternatives }.map {
        val country = if (it.entityId == ids["3041563"]) ad.toString() else "ES"
        if (it.type == GeoType.TERRITORIAL_UNIT) GeoNode(it.entityId, it.type, countsAsCountry = true)
        else GeoNode(it.entityId, it.type, territorialUnitIds = listOf(country))
    }.plus(listOf(
        GeoNode("ES", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("MAD", GeoType.AIRPORT, territorialUnitIds = listOf("ES")),
        GeoNode("other", GeoType.AIRPORT, territorialUnitIds = listOf("ES")),
        GeoNode(airport("LESU"), GeoType.AIRPORT, territorialUnitIds = listOf("ES")),
    )).associateBy { it.id }

    private fun airport(ident: String) = UUID.nameUUIDFromBytes("OURAIRPORTS:$ident".toByteArray()).toString()

    @Test
    fun currentSitesRequireStayAndNeverCreditACity() {
        assertEquals(20, edition.labels.size)
        assertTrue(edition.labels.values.all { it.size == 7 })
        assertEquals(listOf(6, 2, 4, 3), edition.criteria.map { it.alternatives.size })
        val day = LocalDate(2026, 12, 26)
        val sites = mapOf(
            "catalonia" to listOf("LEBL", "LEGE", "LERS", "LEDA"),
            "valencia" to listOf("LEVC", "LEAL", "LECH"),
            "balearics" to listOf("LEPA", "LEIB", "LEMH"),
            "excluded" to listOf("LESU"),
        )
        for ((slot, idents) in sites) for (ident in idents) {
            val id = airport(ident)
            val inbound = FlightSegmentFact("in", "MAD", id, FlightPrecision.DATE_ONLY, day, day)
            val onward = FlightSegmentFact("out", id, "other", FlightPrecision.DATE_ONLY, day, day)
            fun collected(flights: List<FlightSegmentFact>, visits: List<DirectVisitFact> = emptyList()): List<String> {
                val fp = FootprintPolicy.evaluate(flights, emptyList(), visits, nodes)
                assertTrue(fp.cities.isEmpty())
                if (flights.isNotEmpty()) {
                    assertEquals(if (flights.size == 1) LandingClass.STAY else LandingClass.TRANSIT, fp.landings["in"])
                }
                return RegionalPresenceEvaluator.evaluate(edition.criteria, fp, flights)
                    .filter { it.collected }.map { it.criterionId }
            }
            assertEquals(if (ident == "LESU") emptyList() else listOf(slot), collected(listOf(inbound)), ident)
            assertEquals(emptyList<String>(), collected(listOf(inbound, onward)), ident)
            assertEquals(emptyList<String>(), collected(emptyList(), listOf(DirectVisitFact("ground", id))), ident)
        }
    }

    @Test
    fun exactPlacesAndIndependentlyProvenIsoOnly() {
        val visits = listOf("3128760", "sagrada-familia", "2509954", "AD").map {
            DirectVisitFact(it, ids.getValue(it))
        } + DirectVisitFact("spain", "ES")
        val fp = FootprintPolicy.evaluate(emptyList(), emptyList(), visits, nodes)
        fun matches(independent: Boolean) = RegionalPresenceEvaluator.evaluate(
            edition.criteria, fp, emptyList(),
            if (independent) mapOf(ad.toString() to fp.territorialUnits.getValue(ad.toString())) else emptyMap(),
        ).map { it.evidence.size }
        assertEquals(listOf(2, 0, 1, 0), matches(false))
        assertEquals(listOf(2, 1, 1, 0), matches(true))
        val city = FootprintPolicy.evaluate(emptyList(), emptyList(),
            listOf(DirectVisitFact("capital", ids.getValue("3041563"))), nodes)
        assertEquals(listOf("andorra"), RegionalPresenceEvaluator.evaluate(edition.criteria, city, emptyList())
            .filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun invalidEditionsAreRejectedAsAWhole() {
        fun reject(
            names: List<String> = labels,
            rows: List<String> = targets,
            membership: List<String> = review,
            lookup: (CatalanQuartet.Entry) -> List<UUID> = { listOf(it.expectedId ?: ad) },
        ) {
            assertThrows(IllegalArgumentException::class.java) {
                CatalanQuartet.resolve(names, rows, membership, lookup)
            }
        }
        reject(names = labels + labels[1])
        reject(names = labels + labels[2])
        reject(names = labels.dropLast(1))
        reject(names = labels.map { it.replace("Katalonia", "") })
        reject(membership = review.dropLast(1) + review[1])
        reject(rows = targets.filterNot { it.startsWith("balearics\t") })
        reject(rows = targets + targets[1].replace("catalonia", "valencia"))
        reject(rows = targets.map { it.replace("AIRPORT", "TRANSPORT_HUB") })
        reject(rows = targets.map { it.replace("https://", "") })
        reject(rows = targets.map { it.replace("GRO", "BCN") })
        reject(membership = review.map { it.replace("2026-12-26", "2026-12-25") })
        reject(rows = targets.map { it.replace("catalonia\tAIRPORT", "valencia\tAIRPORT") })
        reject { emptyList() }
        reject { listOf(ad, requireNotNull(it.expectedId)) }
        reject { listOf(ad) }
        reject { listOf(it.expectedId ?: UUID.fromString(ids.getValue("LEBL"))) }
    }
}
