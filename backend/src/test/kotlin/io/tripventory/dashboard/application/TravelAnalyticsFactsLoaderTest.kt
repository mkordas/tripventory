package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryFlightOverview
import io.tripventory.countries.application.FlightAirportRead
import io.tripventory.countries.application.FlightLanding
import io.tripventory.countries.application.mappaEpisodeForEvidence
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.mappamundi.MappaEpisode
import io.tripventory.shared.mappamundi.mappaTotals
import io.tripventory.countries.application.OverviewFlightRead
import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.footprint.application.CountrySourceProjection
import io.tripventory.footprint.application.visitFactDate
import io.tripventory.footprint.application.stopFactDate
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.footprint.application.groupedCountryFacts
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class TravelAnalyticsFactsLoaderTest {
    private val date = LocalDate(2024, 3, 10)

    @Test
    fun `Mappa uses the same accepted typed country facts without inventing unknown intervals`() {
        val first = LocalDate(2023, 12, 31)
        val next = LocalDate(2024, 1, 2)
        val span = WrappedSpan(first, next)
        fun evidence(kind: EvidenceSourceKind, range: WrappedSpan?, exact: Boolean) =
            AnalyticsEvidence("country", AnalyticsKind.COUNTRY, range, exact,
                AnalyticsSource(AnalyticsKind.COUNTRY, "same-id", kind))
        val exactVisit = evidence(EvidenceSourceKind.DIRECT_VISIT, span, true)
        val uncertain = exactVisit.copy(exactDays = false)
        val coarse = evidence(EvidenceSourceKind.DIRECT_VISIT, WrappedSpan.year(2024), false)
        val stop = evidence(EvidenceSourceKind.TRIP_STOP, span, false)
        val noStopDates = TripStopFact("same-id", "city", tripStartsOn = first, tripEndsOn = next)
        val measuredStop = noStopDates.copy(stopStartsOn = first, stopEndsOn = next)
        val flight = evidence(EvidenceSourceKind.FLIGHT, WrappedSpan.day(first), true)
        assertEquals(MappaEpisode(2023, first, next), mappaEpisodeForEvidence(exactVisit))
        assertEquals(MappaEpisode(null, null, null), mappaEpisodeForEvidence(uncertain))
        assertEquals(MappaEpisode(2024, null, null), mappaEpisodeForEvidence(coarse))
        assertEquals(MappaEpisode(null, null, null), mappaEpisodeForEvidence(stop, noStopDates))
        assertEquals(MappaEpisode(2023, first, next), mappaEpisodeForEvidence(stop, measuredStop))
        assertEquals(MappaEpisode(2023, null, null), mappaEpisodeForEvidence(stop, measuredStop.copy(stopEndsOn = null)))
        assertEquals(MappaEpisode(2023, first, null), mappaEpisodeForEvidence(flight))
        assertEquals(MappaEpisode(2023, first, next), mappaEpisodeForEvidence(flight, flightStayEnd = next))
        assertEquals(MappaEpisode(2023, first, null), mappaEpisodeForEvidence(flight, flightStayEnd = LocalDate(2023, 12, 30)))
        val totals = mappaTotals(listOf(mappaEpisodeForEvidence(exactVisit), mappaEpisodeForEvidence(flight, flightStayEnd = next),
            mappaEpisodeForEvidence(stop, noStopDates)), 2, null)
        assertEquals(3, totals.episodes)
        assertEquals(2, totals.visits)
        assertEquals(2, totals.knownLengths)
        assertEquals(3, totals.days)
    }

    @Test
    fun `lean Overview airport counts equal all endpoint evidence including unknown and circular arrivals`() {
        val krk = FlightAirportRead(UUID.randomUUID(), "KRK", 50.08, 19.8)
        val cdg = FlightAirportRead(UUID.randomUUID(), "CDG", 49.0, 2.5)
        val unknown = UUID.randomUUID()
        val start = java.time.LocalDate.of(2023, 12, 31)
        val next = java.time.LocalDate.of(2024, 1, 1)
        val timed = OverviewFlightRead(null, null, start, krk, cdg, "LO", start,
            flightId = UUID.randomUUID(), arrivalDate = next)
        val rows = listOf(
            timed,
            timed.copy(flightId = UUID.randomUUID(), timePrecision = "DATE_ONLY", destination = krk,
                destinationAirportId = krk.id, arrivalDate = start),
            timed.copy(flightId = UUID.randomUUID(), destination = null, destinationAirportId = null,
                diverted = true, arrivalDate = null),
            timed.copy(flightId = UUID.randomUUID(), destination = null, destinationAirportId = unknown,
                arrivalDate = null),
            timed.copy(flightId = UUID.randomUUID(), timePrecision = "MONTH", departureDate = next,
                departureSpanStart = next, departureSpanEnd = java.time.LocalDate.of(2024, 1, 31)),
            timed.copy(flightId = UUID.randomUUID(), timePrecision = "YEAR", departureDate = next,
                departureSpanStart = next, departureSpanEnd = java.time.LocalDate.of(2024, 12, 31)),
        )
        val read = CountryFlightOverview(emptyList(), rows, emptySet())
        val facts = AnalyticsFacts(evidence = airportAnalyticsEvidence(read, rows.map { analyticsFlight(it) }))
        for (period in listOf(AnalyticsPeriod.Lifetime, AnalyticsPeriod.Year(2023), AnalyticsPeriod.Year(2024),
            AnalyticsPeriod.Through(2023), AnalyticsPeriod.Through(2024), AnalyticsPeriod.Through(2022))) {
            val actual = overviewAirportCounts(read, period)
            val full = TravelAnalytics.airportMovements(facts, period).mapKeys { UUID.fromString(it.key) }
            assertEquals(full, actual.movements, period.key)
            assertEquals(setOf(2023, 2024), actual.years)
            assertEquals(mapOf(krk.id to "KRK", cdg.id to "CDG"), actual.iataById)
        }
        assertEquals(0, overviewAirportCounts(read, AnalyticsPeriod.Lifetime).movements[unknown])
        assertFalse(unknown in overviewAirportCounts(read, AnalyticsPeriod.Year(2024)).movements)
        assertEquals(5, overviewAirportCounts(read, AnalyticsPeriod.Year(2023)).movements[krk.id])
        assertEquals(3, overviewAirportCounts(read, AnalyticsPeriod.Year(2024)).movements[cdg.id])
    }

    @Test
    fun `country-only grouped geography preserves every original typed source and explicit side path`() {
        val nodes = listOf(
            GeoNode("P", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            GeoNode("Q", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            GeoNode("ancestor", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            GeoNode("territory", GeoType.TERRITORIAL_UNIT, territorialUnitIds = listOf("ancestor")),
            GeoNode("city", GeoType.CITY, territorialUnitIds = listOf("territory")),
            GeoNode("sight", GeoType.ATTRACTION, withinCityId = "city", territorialUnitIds = listOf("P", "Q")),
        ).associateBy(GeoNode::id)
        val direct = DirectVisitFact("same-id", "sight", "P", date, additionalTerritorialUnitIds = listOf("Q"))
        val repeated = listOf(direct, direct.copy(id = "second", occurredOn = null), direct.copy(id = "other-side",
            selectedTerritorialUnitId = "Q", additionalTerritorialUnitIds = emptyList()))
        val manual = DirectVisitFact("manual", "territory", visitSource = "MANUAL_USER")
        val stops = listOf(TripStopFact("same-id", "city", occurredOn = date), TripStopFact("stop2", "city"),
            TripStopFact("equivalent", "city", "P", visitEntityId = "sight"))
        val facts = UserFootprintFacts(emptyList(), stops, repeated + manual, 360)
        fun project(f: UserFootprintFacts) = FootprintPolicy.evaluate(f.flights, f.stops, f.visits, nodes)
        val full = project(facts)
        val groups = facts.groupedCountryFacts()
        val compact = project(groups.representatives)
        fun identity(country: String, because: Because, id: String) = listOf(country, because.sourceKind.name, id) + because.path
        val original = full.territorialUnits.flatMap { (country, reasons) -> reasons.map { identity(country, it, it.sourceId) } }.toSet()
        val expanded = compact.territorialUnits.flatMap { (country, reasons) ->
            reasons.flatMap { because -> groups.sourceIds(because).map { identity(country, because, it) } }
        }.toSet()
        assertEquals(original, expanded)
        assertEquals(full.cities.keys, compact.cities.keys)
        assertEquals(3, groups.representatives.visits.size)
        assertEquals(2, groups.representatives.stops.size)
        assertTrue(expanded.any { it[1] == "TRIP_STOP" && it[2] == "same-id" })
        assertTrue(expanded.any { it[1] == "DIRECT_VISIT" && it[2] == "same-id" })
    }

    @Test
    fun `grouped city and sight evidence preserves distinct actual sources and dates`() {
        val nodes = listOf(
            GeoNode("P", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            GeoNode("Q", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
            GeoNode("city", GeoType.CITY, territorialUnitIds = listOf("P")),
            GeoNode("sight", GeoType.ATTRACTION, withinCityId = "city", territorialUnitIds = listOf("P", "Q")),
        ).associateBy(GeoNode::id)
        val exact = DirectVisitFact("same-id", "sight", "P", date, precision = "EXACT_DAY",
            recordedSpan = WrappedSpan.day(date), additionalTerritorialUnitIds = listOf("Q"))
        val month = exact.copy(id = "month", occurredOn = LocalDate(2023, 5, 1),
            precision = "MONTH", recordedSpan = WrappedSpan.month(2023, 5))
        val otherSide = exact.copy(id = "side", selectedTerritorialUnitId = "Q",
            additionalTerritorialUnitIds = emptyList())
        val unknown = exact.copy(id = "unknown", occurredOn = null, precision = "UNKNOWN", recordedSpan = null)
        val city = DirectVisitFact("city-direct", "city", occurredOn = date,
            precision = "EXACT_DAY", recordedSpan = WrappedSpan.day(date))
        val stop = TripStopFact("same-id", "city", "P", visitEntityId = "sight",
            stopStartsOn = date, stopEndsOn = date)
        val laterStop = stop.copy(id = "later-stop", stopStartsOn = LocalDate(2025, 1, 2),
            stopEndsOn = LocalDate(2025, 1, 2))
        val facts = UserFootprintFacts(emptyList(), listOf(stop, TripStopFact("city-stop", "city"), laterStop),
            listOf(exact, month, otherSide, city, unknown), 360)
        fun project(f: UserFootprintFacts) = FootprintPolicy.evaluate(f.flights, f.stops, f.visits, nodes)
        val full = CountrySourceProjection(facts, project(facts))
        val groups = facts.groupedCountryFacts()
        val compact = CountrySourceProjection(facts, project(groups.representatives), groups)
        val before = placeEvidence(full)
        val after = placeEvidence(compact)
        assertEquals(before.size, after.size)
        assertEquals(before.toSet(), after.toSet())
        assertEquals(2, groups.representatives.stops.size)
        assertEquals(3, groups.representatives.visits.size)
        val sight = after.filter { it.entityId == "sight" && it.kind == AnalyticsKind.SIGHT }
        assertEquals(6, sight.size)
        assertEquals(WrappedSpan.month(2023, 5), sight.single { it.source.id == "month" }.span)
        assertNull(sight.single { it.source.id == "unknown" }.span)
        assertTrue(sight.single { it.source.id == "later-stop" }.exactDays)
        assertEquals(setOf(EvidenceSourceKind.DIRECT_VISIT, EvidenceSourceKind.TRIP_STOP),
            sight.filter { it.source.id == "same-id" }.map { it.source.factKind }.toSet())
        val fullFacts = AnalyticsFacts(evidence = before)
        val compactFacts = AnalyticsFacts(evidence = after)
        for (period in listOf(AnalyticsPeriod.Lifetime, AnalyticsPeriod.Year(2023), AnalyticsPeriod.Year(2024), AnalyticsPeriod.Through(2024))) {
            assertEquals(TravelAnalytics.summarize(fullFacts, period, today = date),
                TravelAnalytics.summarize(compactFacts, period, today = date))
            for (kind in listOf(AnalyticsKind.CITY, AnalyticsKind.SIGHT))
                for (status in io.tripventory.shared.domain.analytics.AnalyticsStatus.entries)
                    assertEquals(TravelAnalytics.items(fullFacts, period, kind, status),
                        TravelAnalytics.items(compactFacts, period, kind, status))
        }
    }

    @Test
    fun `source precision is explicit and legacy sorting date never establishes a stop span`() {
        val visit = DirectVisitFact("v", "entity", occurredOn = date)
        assertNull(visitFactDate(visit).span)
        fun recorded(precision: String, from: String, to: String) = visit.copy(precision = precision,
            occurredOn = LocalDate.parse(from), endsOn = LocalDate.parse(to),
            recordedSpan = io.tripventory.visits.domain.recordedSpan(precision, java.time.LocalDate.parse(from), java.time.LocalDate.parse(to)))
        val month = recorded("MONTH", "2024-03-01", "2024-03-31")
        assertEquals(WrappedSpan.month(2024, 3), visitFactDate(month).span)
        assertFalse(visitFactDate(month).exactDays)
        assertEquals(WrappedSpan.year(2024), visitFactDate(recorded("YEAR", "2024-01-01", "2024-12-31")).span)
        assertTrue(visitFactDate(recorded("EXACT_DAY", "2024-03-10", "2024-03-10")).exactDays)
        assertNull(visitFactDate(visit.copy(precision = "DATE_RANGE")).span)
        val range = recorded("DATE_RANGE", "2024-03-10", "2024-03-12")
        assertFalse(visitFactDate(range.copy(dateSemantics = "WINDOW")).exactDays)
        assertTrue(visitFactDate(range.copy(dateSemantics = "DURATION")).exactDays)
        val stop = TripStopFact("s", "city", occurredOn = date)
        assertNull(stopFactDate(stop).span, "Legacy on_date may come from UTC timestamp")
        val trip = stop.copy(tripStartsOn = LocalDate(2024, 3, 1), tripEndsOn = LocalDate(2024, 3, 31))
        assertFalse(stopFactDate(trip).exactDays)
        assertEquals(WrappedSpan.month(2024, 3), stopFactDate(trip).span)
        assertEquals(WrappedSpan.day(date), stopFactDate(trip.copy(stopStartsOn = date)).span)
        assertFalse(stopFactDate(trip.copy(stopStartsOn = date)).exactDays)
        assertTrue(stopFactDate(trip.copy(stopStartsOn = date, stopEndsOn = date)).exactDays)
    }

    @Test
    fun `coarse diverted flight and propagated visit preserve actual identity and source date`() {
        val origin = FlightAirportRead(UUID.randomUUID(), "KRK", 50.08, 19.8)
        val destination = FlightAirportRead(UUID.randomUUID(), "LHR", 51.47, -0.46)
        val segment = UUID.randomUUID()
        val country = UUID.randomUUID()
        val excludedCountry = UUID.randomUUID()
        val row = OverviewFlightRead(
            departure = null, arrival = null, departureDate = java.time.LocalDate.of(2024, 1, 1),
            origin = origin, destination = destination, carrier = null, scheduledDepartureDate = java.time.LocalDate.of(2024, 1, 1),
            timePrecision = "YEAR", departureSpanStart = java.time.LocalDate.of(2024, 1, 1),
            departureSpanEnd = java.time.LocalDate.of(2024, 12, 31), flightId = segment, diverted = true,
        )
        val flight = analyticsFlight(row)
        assertEquals(destination.id.toString(), flight.destinationAirportId)
        assertEquals(WrappedSpan.year(2024), flight.departureSpan)
        assertNull(flight.airMinutes)
        assertTrue(flight.diverted)
        assertTrue(checkNotNull(flight.distanceKm) > 1000)
        val landing = FlightLanding(segment, "", "KRK", "LHR", country, "Country", null, "2024", null, true, "COUNT")
        val direct = DirectVisitFact("visit", "city", occurredOn = LocalDate(2024, 3, 1), precision = "MONTH",
            recordedSpan = WrappedSpan.month(2024, 3))
        val manual = DirectVisitFact("manual", excludedCountry.toString(), precision = "UNKNOWN")
        val source = Because(BecauseKind.PROPAGATED, "visit", listOf("city", country.toString()), LocalDate(2026, 12, 1),
            sourceKind = EvidenceSourceKind.DIRECT_VISIT)
        val mark = Because(BecauseKind.DIRECT_VISIT, "manual", listOf(excludedCountry.toString()))
        val result = FootprintResult(emptyMap(), emptyMap(), mapOf("city" to listOf(source, source)), mapOf(country.toString() to listOf(source, source),
            excludedCountry.toString() to listOf(mark)), emptySet(), emptyList())
        val projection = FootprintProjection(UserFootprintFacts(emptyList(), emptyList(), listOf(direct, manual), 1440), result)
        val events = analyticsEvidence(CountryFlightOverview(listOf(landing), listOf(row), emptySet()), listOf(flight), projection)
        assertEquals(2, events.count { it.kind == AnalyticsKind.AIRPORT })
        assertFalse(events.any { it.kind == AnalyticsKind.COUNTRY }, "Country credit is supplied by the shared CountryEvidenceReader")
        assertTrue(events.filter { it.kind == AnalyticsKind.AIRPORT }.all { it.span == WrappedSpan.year(2024) && !it.exactDays })
        val city = events.single { it.kind == AnalyticsKind.CITY }
        assertEquals(WrappedSpan.month(2024, 3), city.span, "Because.occurredOn is not the authoritative date")
        assertEquals(EvidenceSourceKind.DIRECT_VISIT, city.source.factKind)
        assertFalse(city.exactDays)
    }

    @Test
    fun `unknown actual destination and split clocks never create a route or duration`() {
        val origin = FlightAirportRead(UUID.randomUUID(),"KRK",50.08,19.8)
        val row = OverviewFlightRead(Instant.parse("2023-12-31T23:00:00Z"),Instant.parse("2024-01-01T07:00:00Z"),
            java.time.LocalDate.of(2023,12,31),origin,null,"LO",java.time.LocalDate.of(2023,12,31),
            flightId=UUID.randomUUID(),diverted=true,coherentDuration=false)
        val flight = analyticsFlight(row)
        assertNull(flight.destinationAirportId)
        assertNull(flight.distanceKm)
        assertNull(flight.airMinutes)
        val evidence = airportAnalyticsEvidence(CountryFlightOverview(emptyList(),listOf(row),emptySet()),listOf(flight))
        assertEquals(listOf(origin.id.toString()),evidence.map { it.entityId })
        assertEquals(480,analyticsFlight(row.copy(coherentDuration=true)).airMinutes)
    }

    @Test
    fun `timed flight uses distinct recorded origin and destination local days`() {
        val origin = FlightAirportRead(UUID.randomUUID(), "LHR", 51.47, -0.46)
        val destination = FlightAirportRead(UUID.randomUUID(), "JFK", 40.64, -73.78)
        val row = OverviewFlightRead(Instant.parse("2023-12-31T23:00:00Z"), Instant.parse("2024-01-01T07:00:00Z"),
            java.time.LocalDate.of(2023, 12, 31), origin, destination, "BA", java.time.LocalDate.of(2023, 12, 30),
            flightId = UUID.randomUUID(), arrivalDate = java.time.LocalDate.of(2024, 1, 1))
        val flight = analyticsFlight(row)
        val projection = FootprintProjection(UserFootprintFacts(emptyList(), emptyList(), emptyList(), 1440),
            FootprintResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptySet(), emptyList()))
        val evidence = analyticsEvidence(CountryFlightOverview(emptyList(), listOf(row), emptySet()), listOf(flight), projection)
        assertEquals(480, flight.airMinutes)
        assertEquals(WrappedSpan.day(LocalDate(2023, 12, 31)), flight.departureSpan)
        assertEquals(WrappedSpan.day(LocalDate(2024, 1, 1)), evidence.single { it.entityId == destination.id.toString() }.span)
        assertEquals(0, evidence.count { it.kind == AnalyticsKind.COUNTRY }, "Transit/takeoff cannot credit countries")
    }
}
