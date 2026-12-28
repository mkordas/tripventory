package io.tripventory.achievements.application

import io.tripventory.aviation.application.AircraftCatalog
import io.tripventory.aviation.application.AircraftTypeEntry
import io.tripventory.aviation.application.AirlineEntry
import io.tripventory.countries.application.CountryMemberFact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.util.UUID

class AviationCollectorMembershipTest {
    private val a = UUID.randomUUID()
    private val b = UUID.randomUUID()
    private val c = UUID.randomUUID()
    private fun aircraft(code: String, family: String, propulsion: String = "JET", classic: Boolean = false) =
        AircraftTypeEntry(code, "Maker", family, code, propulsion, 100, "OUT_OF_PRODUCTION", classic, "fixture")
    private val membership = AviationCollectorMembership(
        listOf(aircraft("A320", "A320"), aircraft("A321", "A320"), aircraft("AT72", "ATR", "TURBOPROP", true)),
        listOf(
            AirlineEntry("OLD", "XX", "Old", "PL", 1980, 2000, "fixture"),
            AirlineEntry("NEW", "XX", "New", "DE", 2010, null, "fixture"),
            AirlineEntry("OTH", "YY", "Other", "PL", 1990, null, "fixture"),
        ),
    )
    private fun fact(id: String, year: Int?, op: String?, marketing: String? = null, reverse: Boolean = false, actual: Boolean = true) =
        CompletedFlightFact(
            if (reverse) b else a, if (reverse) a else b, null, id, op, marketing, year, 12, actual,
        )

    @Test
    fun `first flights follow catalogue makers and require unambiguous completed segments`() {
        val catalogue = checkNotNull(javaClass.getResourceAsStream("/catalogue/aircraft-types.tsv"))
            .bufferedReader().use { AircraftCatalog.parse(it.readText()) }
        val collector = AviationCollectorMembership(catalogue, emptyList())
        val examples = mapOf(
            "A320" to "FLOWN_MAKER_AIRBUS",
            "B738" to "FLOWN_MAKER_BOEING",
            "E190" to "FLOWN_MAKER_EMBRAER",
            "DH8D" to "FLOWN_MAKER_DHC",
            "AT72" to "FLOWN_MAKER_ATR",
            "CRJ9" to "FLOWN_MAKER_BOMBARDIER",
            "MD82" to "FLOWN_MAKER_MCDONNELL_DOUGLAS",
            "C172" to "FLOWN_MAKER_CESSNA",
            "F100" to "FLOWN_MAKER_FOKKER",
            "SF34" to "FLOWN_MAKER_SAAB",
            "B190" to "FLOWN_MAKER_BEECHCRAFT",
            "B462" to "FLOWN_MAKER_BAE_SYSTEMS",
        )
        fun flight(id: String, code: String?) = fact(id, 2024, null).copy(aircraftTypeCode = code)
        fun awards(vararg flights: CompletedFlightFact) =
            collector.resolve(AchievementInputs(completedFlightFacts = flights.toList()))
                .filterKeys { it.startsWith("FLOWN_MAKER_") }
        val all = awards(*examples.keys.map { flight(it, it) }.toTypedArray())
        assertEquals(examples.entries.associate { (code, set) -> set to setOf(code) }, all)
        val first = flight("a", " a320 ")
        val repeated = awards(first, first, flight("b", "A321"), flight("c", "ZZZZ"), flight("d", null))
        assertEquals(mapOf("FLOWN_MAKER_AIRBUS" to setOf("a")), repeated.filterValues { it.isNotEmpty() })
        assertEquals(awards(), awards(first, flight("a", "B738")))
        assertFalse("FLOWN_MAKER_AIRBUS" in collector.resolve(AchievementInputs(aircraftTypeIds = setOf("A320"))))
    }

    @Test
    fun `calendar counts each eligible segment once across years and preserves missing history`() {
        val first = fact("1", 2024, null)
        val result = membership.resolveWithCalendar(AchievementInputs(completedFlightFacts = listOf(
            first, first, fact("2", 2025, null), fact("3", 2025, null).copy(departureMonth = 1),
            first.copy(segmentId = "4", departureMonth = null), first.copy(segmentId = "5", departureMonth = 13),
            first.copy(segmentId = "6"), first.copy(segmentId = "6", departureMonth = 2),
        )))
        assertEquals(setOf("1", "12"), result.collected["FLIGHT_MONTHS"])
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2), result.monthlyFlights)
        assertEquals(List(12) { 0 }, membership.resolveWithCalendar(AchievementInputs(completedFlightFacts = emptyList())).monthlyFlights)
        assertEquals(null, membership.resolveWithCalendar(AchievementInputs()).monthlyFlights)
    }

    @Test
    fun `known types group by lineage without counting unknown codes or variants twice`() {
        val sets = membership.resolve(AchievementInputs(aircraftTypeIds = setOf(" a320 ", "A321", "AT72", "ZZZZ")))
        assertEquals(3, sets.getValue("KNOWN_AIRCRAFT_TYPES").size)
        assertEquals(2, sets.getValue("AIRCRAFT_FAMILIES").size)
        assertEquals(1, sets.getValue("AIRCRAFT_MANUFACTURERS").size)
        assertEquals(1, sets.getValue("PROPELLER_FAMILIES").size)
        assertEquals(setOf("AT72"), sets.getValue("CLASSIC_AIRCRAFT"))
        assertFalse("COMPLETED_FLIGHTS" in sets)
    }

    @Test
    fun `events are deduplicated and routes are undirected with no invented diversion or operator`() {
        val first = fact("1", 1998, "XX", "YY")
        val second = fact("2", 2024, "OTH", reverse = true)
        val third = fact("3", 2024, null, "XX")
        val unknown = fact("4", null, "XX", actual = false).copy(destinationAirportId = c)
        val sets = membership.resolve(AchievementInputs(
            airportIds = setOf(a, b, c), completedFlightFacts = listOf(first, first, second, third, unknown),
        ))
        assertEquals(setOf("1", "2", "3", "4"), sets.getValue("COMPLETED_FLIGHTS"))
        assertEquals(1, sets.getValue("FLOWN_ROUTES").size)
        assertEquals(setOf(a.toString(), b.toString()), sets.getValue("FLOWN_AIRPORTS"))
        assertEquals(setOf("OLD:1980", "OTH:1990", "NEW:2010"), sets.getValue("RECORDED_CARRIERS"))
        assertEquals(setOf("OLD:1980"), sets.getValue("HISTORICAL_CARRIERS"))
        assertEquals(setOf("PL", "DE"), sets.getValue("CARRIER_COUNTRIES"))
        assertEquals(1, sets.getValue("MULTI_CARRIER_ROUTES").size)
        assertEquals(setOf("12"), sets.getValue("FLIGHT_MONTHS"))
        assertEquals(setOf("1998", "2024"), sets.getValue("FLIGHT_YEARS"))
        val corrected = membership.resolve(AchievementInputs(completedFlightFacts = listOf(first, third)))
        assertEquals(emptySet<String>(), corrected.getValue("MULTI_CARRIER_ROUTES"))
        assertEquals(2, corrected.getValue("COMPLETED_FLIGHTS").size)
    }

    @Test
    fun `continental membership excludes non UN territory and unmapped geography`() {
        val poland = UUID.randomUUID()
        val japan = UUID.randomUUID()
        val members = listOf(
            CountryMemberFact(poland, listOf("UN_MEMBER_STATE"), null, "POL"),
            CountryMemberFact(japan, listOf("UN_MEMBER_STATE"), null, "JPN"),
            CountryMemberFact(UUID.randomUUID(), listOf("TERRITORY"), null, "HKG"),
            CountryMemberFact(UUID.randomUUID(), listOf("UN_MEMBER_STATE"), null, "ZZZ"),
        )
        val resolved = ContinentalAchievementMembership().resolve(members)
        assertEquals(setOf(poland.toString()), resolved.getValue("UN_CONTINENT_EU"))
        assertEquals(setOf(japan.toString()), resolved.getValue("UN_CONTINENT_AS"))
        assertEquals(2, resolved.values.sumOf { it.size })
    }
}
