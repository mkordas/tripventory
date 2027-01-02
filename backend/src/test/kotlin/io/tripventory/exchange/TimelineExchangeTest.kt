package io.tripventory.exchange

import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.domain.timeline.TimelineDecoder
import io.tripventory.shared.domain.timeline.TimelineDemo
import io.tripventory.shared.domain.timeline.TimelineImport
import io.tripventory.shared.domain.timeline.TimelineImportVisit
import io.tripventory.shared.domain.timeline.TimelinePlace
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The film page reads a Timeline file by itself. What it sends must fit the existing importer, and both must read the same visits. */
class TimelineExchangeTest {
    @Test
    fun theFileImporterAndTheFilmReadTheSameVisits() {
        val text = TimelineDemo.export().text()
        val old = readExchange("timeline.json", text.toByteArray()).single().visits
        val new = TimelineDecoder().apply { feed(text.encodeToByteArray()) }.finish().visits
        assertEquals(new.map { it.lat to it.lon }, old.map { it.latitude to it.longitude })
        assertEquals(new.map { it.start.date?.toString() }, old.map { it.time.startsOn })
    }

    @Test
    fun chosenVisitsArriveWithTheirCatalogueIdentityAndLocalDays() {
        fun day(text: String) = LocalDate.parse(text).toEpochDays().toInt()
        fun place(id: String, kind: TimelinePlaceKind) = TimelinePlace(id, kind, listOf("ITA"), doubleArrayOf(41.9), doubleArrayOf(12.5))
        val text = TimelineImport.exchange(listOf(
            TimelineImportVisit("a", "1", "ITA", place("g3169070", TimelinePlaceKind.CITY), day("2026-04-18"), day("2026-04-20"), null, emptyList()),
            TimelineImportVisit("b", "1", "ITA", place("u91", TimelinePlaceKind.UNESCO), day("2026-04-19"), day("2026-04-19"), null, emptyList()),
            TimelineImportVisit("c", "2", "ISL", null, null, null, null, emptyList()),
        ), { mapOf("g3169070" to "Rome", "u91" to "Historic Centre of Rome").getValue(it) }, { "Iceland" }, { "Trip ${it.size}" })
        val asked = mutableListOf<ExternalIds>()
        val journeys = readExchange("tripventory-timeline.json", text.toByteArray(), lookup = { ids -> asked += ids; ids.values.singleOrNull()?.let { "geo-$it" } })
        assertEquals(listOf("Trip 2", "Trip 1"), journeys.map { it.title })
        assertEquals(listOf(mapOf("geonames" to "3169070"), mapOf("unesco_whc" to "91")), asked.filter { it.isNotEmpty() })
        val (rome, centre) = journeys.first().visits
        assertEquals("geo-3169070", rome.geoEntityId); assertEquals("geo-91", centre.geoEntityId)
        assertEquals("2026-04-18" to "2026-04-20", rome.time.startsOn to rome.time.endsOn)
        assertEquals("2026-04-19", centre.time.startsOn)
        val iceland = journeys.last().visits.single()
        assertEquals("Iceland", iceland.rawMention); assertEquals(StoryTimeDto().startsOn, iceland.time.startsOn)
        assertTrue(journeys.all { it.flights.isEmpty() && it.legs.isEmpty() })
        assertTrue(journeys.flatMap { it.visits }.all { it.latitude == null && it.longitude == null })
        assertNull(iceland.geoEntityId)
    }
}
