package io.tripventory.exchange

import io.tripventory.shared.api.*
import org.junit.jupiter.api.Test
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*

class ExchangeFormatsSafetyTest {
    private fun ics(vararg records: String) = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" +
        records.joinToString("\r\n") { "BEGIN:VEVENT\r\n$it\r\nEND:VEVENT" } + "\r\nEND:VCALENDAR\r\n"

    @Test
    fun calendarUsesOnlyLatestNonCancelledEvent() {
        val old = "UID:trip-1\r\nSEQUENCE:1\r\nLOCATION:Rome\r\nDTSTART:20230801"
        val current = "UID:trip-1\r\nSEQUENCE:2\r\nLOCATION:Siena\r\nDTSTART:20230802"
        val cancelled = "UID:trip-1\r\nSEQUENCE:3\r\nSTATUS:CANCELLED"
        assertTrue(readCalendar(ics(old, current, cancelled)).isEmpty())
        assertEquals("Siena", readCalendar(ics(current, old, current)).single().visits.single().rawMention)
        assertFails { readCalendar(ics(current, current.replace("Siena", "Florence"))) }
        assertTrue(readCalendar(ics(old).replace("VERSION:2.0", "VERSION:2.0\r\nMETHOD:CANCEL")).isEmpty())
    }

    @Test
    fun calendarRefusesUnexpandedOrUncertainOccurrenceDates() {
        val valid = "LOCATION:Rome\r\nDTSTART:20240229"
        for (unsupported in listOf("RRULE:FREQ=YEARLY", "RECURRENCE-ID:20240229",
            "RDATE:20250228", "EXDATE:20240229", "DURATION:P2D")) {
            assertFails { readCalendar(ics("$valid\r\n$unsupported")) }
        }
        assertFails { readCalendar(ics(valid.replace("20240229", "20230229"))) }
        assertFails { readCalendar(ics(valid.replace("20240229", "20240229T233000Z"))) }
        assertFails { readCalendar(ics("$valid\r\nDTEND:20240228")) }
        assertFails { readCalendar(ics("$valid\r\nSEQUENCE:1")) }
    }

    @Test
    fun calendarIgnoresNestedAlarmAndKeepsExclusiveAllDayEnd() {
        val event = "uid:trip-2\r\nsequence:1\r\nlocation;ALTREP=\"http://example.test/a:b\":Rome\r\n" +
            "dtstart;VALUE=DATE:20240229\r\ndtend;VALUE=DATE:20240302\r\n" +
            "BEGIN:VALARM\r\nDTSTART:20240228T080000\r\nSUMMARY:Reminder\r\nEND:VALARM"
        val place = readCalendar(ics(event)).single().visits.single()
        assertEquals("Rome", place.rawMention)
        assertEquals("2024-02-29", place.time.startsOn)
        assertEquals("2024-03-01", place.time.endsOn)
        assertEquals("DURATION", place.time.semantics)
    }

    @Test
    fun zipPreservesIndependentVisitAndFlightWithoutInventingJourney() {
        val grouped = StoryJourneyDraftDto("group", "Group", visits = listOf(visit("a", "Rome", "--08")))
        val standaloneVisit = StoryJourneyDraftDto("standalone-v", "Siena", visits = listOf(visit("v", "Siena", "--08")))
        val standaloneFlight = StoryJourneyDraftDto("standalone-f", "Flight", flights = listOf(
            StoryFlightDraftDto("f", originIata = "WAW", destinationIata = "FCO",
                departureDate = "2024-02-29", timePrecision = "DATE_ONLY")
        ))
        val encoded = writeExchange("zip", listOf(grouped, standaloneVisit, standaloneFlight))
        val decoded = readExchange(encoded.name, Base64.getDecoder().decode(encoded.base64))
        assertEquals(3, decoded.size)
        assertEquals(1, decoded.count { !it.clientKey.startsWith("standalone-") })
        val independent = decoded.filter { it.clientKey.startsWith("standalone-") }
        assertEquals(2, independent.size)
        assertEquals("--08", independent.single { it.visits.size == 1 }.visits.single().time.rawExpression)
        assertEquals("FCO", independent.single { it.flights.size == 1 }.flights.single().destinationIata)
        assertTrue(independent.all { it.legs.isEmpty() && it.orderEdges.isEmpty() })
        val malformed = tables(listOf(standaloneVisit.copy(visits = listOf(visit("v1", "Rome"), visit("v2", "Siena")))))
        assertFails { readTables(malformed) }
        val legacy = tables(listOf(grouped)).toMutableMap()
        legacy["journeys.csv"] = "journey_id,title,order_mode\r\ngroup,Group,UNORDERED\r\n"
        assertFalse(readTables(legacy).single().clientKey.startsWith("standalone-"))
    }

    @Test
    fun zipRetainsExplicitPortablePlaceWithSidesAndActualFlightFacts() {
        val place = visit("peak", "Matterhorn", "--08", "CH").copy(
            geoEntityId = "source-place", entityType = "ATTRACTION",
            countrySideIds = listOf("private-side-id"), countrySideCodes = listOf("CH")
        )
        val departure = StoryPortableFlightMomentDto("2024-02-29T22:00:00","Europe/Warsaw","+01:00","2024-02-29T21:00:00Z")
        val scheduledArrival = StoryPortableFlightMomentDto("2024-02-29T23:50:00","Europe/Rome","+01:00","2024-02-29T22:50:00Z")
        val actualArrival = StoryPortableFlightMomentDto("2024-03-01T01:00:00","Europe/Rome","+01:00","2024-03-01T00:00:00Z")
        val facts = StoryPortableFlightFactsDto(
            scheduledDeparture = departure, scheduledArrival = scheduledArrival, actualDeparture = departure,
            actualArrival = actualArrival, actualDestinationCode = "LIRF",
            actualDestinationAirportId = "private-airport-id",
            actualDestinationOptions = listOf(AirportOptionDto("private-airport-id","LIRF","Rome"))
        )
        val flight = StoryFlightDraftDto("f", originIata = "EPWA", destinationIata = "LIMC",
            departureDate = "2024-02-29", departureTime = "22:00:00",
            arrivalDate = "2024-02-29", arrivalTime = "23:50:00",
            timePrecision = "EXACT_INSTANT", status = "DIVERTED", portableFlight = facts)
        val trip = journey("Italy", listOf(place), listOf(flight))
        val encoded = writeExchange("zip", listOf(trip), externalIds = mapOf("source-place" to mapOf("wikidata" to "Q1")))
        val decoded = readExchange(encoded.name, Base64.getDecoder().decode(encoded.base64)) { refs ->
            if (refs["wikidata"] == "Q1") "resolved-place" else null
        }.single()
        val imported = decoded.visits.single()
        assertEquals("resolved-place", imported.geoEntityId)
        assertEquals("ATTRACTION", imported.entityType)
        assertEquals(listOf("CH"), imported.countrySideCodes)
        assertTrue(imported.countrySideIds.isEmpty())
        val importedFlight = decoded.flights.single()
        assertEquals("DIVERTED", importedFlight.status)
        assertEquals("EXACT_INSTANT", importedFlight.timePrecision)
        assertEquals("LIMC", importedFlight.destinationIata)
        assertEquals("22:00:00", importedFlight.departureTime)
        assertEquals("LIRF", importedFlight.portableFlight?.actualDestinationCode)
        assertEquals(scheduledArrival, importedFlight.portableFlight?.scheduledArrival)
        assertEquals(actualArrival, importedFlight.portableFlight?.actualArrival)
        assertNull(importedFlight.portableFlight?.actualDestinationAirportId)
        assertTrue(importedFlight.portableFlight?.actualDestinationOptions.orEmpty().isEmpty())
    }

    @Test
    fun spreadsheetDatesCannotNormalizeImpossibleCalendarDays() {
        fun read(value: String) = readExchange("flights.csv", "date,from,to\r\n$value,WAW,FCO\r\n".toByteArray())
        for (bad in listOf("31.2.2024", "2/31/2024", "29.2.2023")) assertFails { read(bad) }
        assertEquals("2024-02-29", read("29.2.2024").single().flights.single().departureDate)
    }

    @Test
    fun legacyFlightLogDoesNotInventArrivalOrJourney() {
        val flights = readExchange("flights.csv",
            "Date,From,To,Flight_Number\r\n2020-02-10,EPWA,LIRF,LO1\r\n2020-02-11,EPWA,LIRF,LO2\r\n".toByteArray())
        assertEquals(2,flights.size)
        assertTrue(flights.all { it.clientKey.startsWith("standalone-") && it.orderEdges.isEmpty() })
        assertTrue(flights.all { j -> j.flights.single().let {
            it.arrivalDate == null && it.portableFlight?.legacyScheduledOnly == true &&
                it.portableFlight?.arrivalDateNeedsReview == true
        } })
        assertEquals(listOf("2020-02-10","2020-02-11"),flights.map { it.flights.single().departureDate })
        val places = readExchange("visits.csv","place,date\r\nRome,2020-02-10\r\nSiena,2020-02-11\r\n".toByteArray())
        assertEquals(2,places.size)
        assertTrue(places.all { it.clientKey.startsWith("standalone-") && it.visits.size == 1 })
    }

    @Test
    fun locationDatesKeepExplicitLocalDayAndDoNotInventUtcVisitDay() {
        assertEquals("2024-02-29", locationDate("2024-02-29"))
        assertEquals("2024-02-29", locationDate("2024-02-29T23:30:00-02:00"))
        assertEquals("2024-03-01", locationDate("2024-03-01T00:30:00+02:00"))
        for (unknown in listOf("2024-03-01T00:30:00Z", "2024-03-01T00:30:00+00:00",
            "2024-03-01T00:30:00-00:00", "2024-03-01T00:30:00")) {
            assertNull(locationDate(unknown))
        }
        assertFails { locationDate("2024-02-30T12:00:00+02:00") }
        assertFails { locationDate("2024-02-29nonsense") }
    }

    @Test
    fun gpxAndKmlAcceptStandardTimestampsWithoutInventedLocalDay() {
        val gpx = """<gpx version="1.1" creator="fixture" xmlns="http://www.topografix.com/GPX/1/1">
            <wpt lat="41.9" lon="12.5"><time>2024-03-01T00:30:00Z</time><name>Rome</name></wpt>
            <rte><rtept lat="43.3" lon="11.3"><time>2024-02-29T23:30:00-02:00</time><name>Siena</name></rtept></rte>
            </gpx>"""
        val gpxVisits = readExchange("trip.gpx", gpx.toByteArray()).single().visits
        assertEquals(2, gpxVisits.size)
        assertEquals(StoryTimeDto(), gpxVisits.single { it.rawMention == "Rome" }.time)
        val local = gpxVisits.single { it.rawMention == "Siena" }.time
        assertEquals("EXACT_DAY", local.precision)
        assertEquals("2024-02-29", local.startsOn)

        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Document>
            <Placemark><name>Rome</name><TimeStamp><when>2024-03-01T00:30:00+02:00</when></TimeStamp><Point><coordinates>12.5,41.9,0</coordinates></Point></Placemark>
            <Placemark><name>Siena</name><TimeStamp><when>2024-02-29</when></TimeStamp><Point><coordinates>11.3,43.3,0</coordinates></Point></Placemark>
            <Placemark><name>Florence</name><TimeStamp><when>2024-03-01T00:30:00Z</when></TimeStamp><Point><coordinates>11.2,43.7,0</coordinates></Point></Placemark>
            </Document></kml>"""
        val kmlVisits = readExchange("trip.kml", kml.toByteArray()).flatMap { it.visits }
        assertEquals(3, kmlVisits.size)
        assertEquals("2024-03-01", kmlVisits.single { it.rawMention == "Rome" }.time.startsOn)
        assertEquals("2024-02-29", kmlVisits.single { it.rawMention == "Siena" }.time.startsOn)
        assertEquals(StoryTimeDto(), kmlVisits.single { it.rawMention == "Florence" }.time)
    }

    @Test
    fun timelineAndPolarstepsKeepLocationsWithUtcEpochOrLocalOffset() {
        val timeline = """{"semanticSegments":[
            {"startTime":"2024-02-29T23:30:00-02:00","name":"Rome","visit":{"topCandidate":{"placeLocation":{"latLng":"41.9°,12.5°"}}}},
            {"startTime":"2024-03-01T00:30:00Z","name":"Siena","visit":{"topCandidate":{"placeLocation":{"latLng":"43.3°,11.3°"}}}},
            {"startTime":"2024-02-29","name":"Florence","visit":{"topCandidate":{"placeLocation":{"latLng":"43.7°,11.2°"}}}}
        ]}"""
        val places = readExchange("timeline.json", timeline.toByteArray()).single().visits
        assertEquals(3, places.size)
        assertEquals("2024-02-29", places.single { it.rawMention == "Rome" }.time.startsOn)
        assertEquals(StoryTimeDto(), places.single { it.rawMention == "Siena" }.time)
        assertEquals("2024-02-29", places.single { it.rawMention == "Florence" }.time.startsOn)

        val oldTimeline = """{"timelineObjects":[{"placeVisit":{"location":{"name":"Rome","latitudeE7":419000000,"longitudeE7":125000000},
            "duration":{"startTimestampMs":"1709253000000"}}}]}"""
        val epochVisit = readExchange("timeline.json", oldTimeline.toByteArray()).single().visits.single()
        assertEquals("Rome", epochVisit.rawMention)
        assertEquals(StoryTimeDto(), epochVisit.time)

        val polarsteps = """{"steps":[{"name":"Siena","location":{"latitude":43.3,"longitude":11.3},"start_time":1709253000}]}"""
        val step = readExchange("steps.json", polarsteps.toByteArray()).single().visits.single()
        assertEquals("Siena", step.rawMention)
        assertEquals(StoryTimeDto(), step.time)
    }

    @Test
    fun geoJsonExplicitLocalDateAndUtcInstantRetainDifferentPrecision() {
        val geoJson = """{"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"name":"Rome","date":"2024-02-29"},"geometry":{"type":"Point","coordinates":[12.5,41.9]}},
            {"type":"Feature","properties":{"name":"Siena","date":"2024-03-01T00:30:00Z"},"geometry":{"type":"Point","coordinates":[11.3,43.3]}}
        ]}"""
        val visits = readExchange("trip.geojson", geoJson.toByteArray()).single().visits
        assertEquals("2024-02-29", visits.single { it.rawMention == "Rome" }.time.startsOn)
        assertEquals(StoryTimeDto(), visits.single { it.rawMention == "Siena" }.time)
    }

    @Test
    fun observedTrackEndpointsAreOptInCoordinateCandidatesOnly() {
        val samples = listOf(
            "track.gpx" to """<gpx version="1.1" creator="fixture" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
                <trkpt lat="41.9" lon="12.5"><time>2024-02-29T23:30:00Z</time></trkpt>
                <trkpt lat="43.3" lon="11.3"><time>2024-03-01T10:00:00Z</time></trkpt>
                </trkseg></trk></gpx>""",
            "track.tcx" to """<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">
                <Activities><Activity><Lap><Track><Trackpoint><Position><LatitudeDegrees>41.9</LatitudeDegrees><LongitudeDegrees>12.5</LongitudeDegrees></Position></Trackpoint>
                <Trackpoint><Position><LatitudeDegrees>43.3</LatitudeDegrees><LongitudeDegrees>11.3</LongitudeDegrees></Position></Trackpoint></Track></Lap></Activity></Activities></TrainingCenterDatabase>""",
            "track.kml" to """<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark><name>Rome route</name>
                <LineString><coordinates>12.5,41.9,0 11.3,43.3,0</coordinates></LineString></Placemark></kml>""",
            "track.geojson" to """{"type":"Feature","properties":{"name":"Rome","country":"IT","date":"2024-02-29"},
                "geometry":{"type":"LineString","coordinates":[[12.5,41.9],[11.3,43.3]]}}""",
            "timeline.json" to """{"locations":[{"name":"Rome","latitudeE7":419000000,"longitudeE7":125000000,"timestamp":"2024-02-29T23:30:00Z"},
                {"name":"Siena","latitudeE7":433000000,"longitudeE7":113000000,"timestamp":"2024-03-01T10:00:00Z"}]}"""
        )
        for ((filename, data) in samples) {
            val candidates = readExchange(filename,data.toByteArray()).flatMap { it.visits }
            assertEquals(2,candidates.size,filename)
            assertEquals(listOf(41.9 to 12.5,43.3 to 11.3),candidates.map { it.latitude to it.longitude },filename)
            assertTrue(candidates.all { !it.included && it.needsResolution && it.geoEntityId == null },filename)
            assertTrue(candidates.all { it.provenanceNote == "TRACK_ENDPOINT_CANDIDATE" },filename)
            assertTrue(candidates.all { it.rawMention == "${it.latitude}, ${it.longitude}" && it.countryCode == null },filename)
            assertTrue(candidates.all { it.time == StoryTimeDto() },filename)
        }
    }

    @Test
    fun portableOrderProjectionRespectsImportRelationLimitWithoutDiscardingKnownPrecedence() {
        fun graph(count: Int): Pair<List<StoryOrderEdgeDto>,Set<String>> {
            val before = (1..count).map { "before-$it" }
            val after = (1..count).map { "after-$it" }
            return (before.map { StoryOrderEdgeDto(it,"omitted-flight") } +
                after.map { StoryOrderEdgeDto("omitted-flight",it) }) to (before + after).toSet()
        }
        val (edges, nodes) = graph(100)
        val projected = projectPortableOrder(edges,nodes)
        assertEquals(10_000, projected.size)
        assertEquals((1..100).flatMap { from ->
            (1..100).map { to -> StoryOrderEdgeDto("before-$from","after-$to") }
        }.toSet(), projected.toSet())

        val (tooMany, retained) = graph(101)
        val failure = assertFailsWith<IllegalArgumentException> { projectPortableOrder(tooMany,retained) }
        assertEquals("Exported ordering exceeds 10,000 relations", failure.message)

        val full = StoryJourneyDraftDto("full", "Full graph", orderMode = "PARTIAL",
            visits = nodes.map { visit(it,it) }, orderEdges = projected)
        val extra = StoryJourneyDraftDto("extra", "Extra graph", orderMode = "PARTIAL",
            visits = listOf(visit("a","A"),visit("b","B")),
            orderEdges = listOf(StoryOrderEdgeDto("a","b")))
        fun roundTrip(format: String, records: List<StoryJourneyDraftDto>): List<StoryJourneyDraftDto> {
            val file = writeExchange(format,records)
            return readExchange(file.name,Base64.getDecoder().decode(file.base64))
        }
        assertEquals(10_000, roundTrip("zip",listOf(full)).single().orderEdges.size)
        assertEquals(listOf(10_000,1), roundTrip("tvx",listOf(full,extra)).map { it.orderEdges.size })
        val zipFailure = assertFailsWith<IllegalArgumentException> { writeExchange("zip",listOf(full,extra)) }
        assertEquals("CSV ZIP ordering exceeds 10,000 relations; export TVX instead", zipFailure.message)
        assertFailsWith<IllegalArgumentException> {
            writeExchange("tvx",listOf(full.copy(orderEdges = projected + StoryOrderEdgeDto("after-1","after-2"))))
        }
    }

    @Test
    fun gpxLabelsVisitDestinationAndRetainsOnlyRecordedTrackSample() {
        val trip = journey("Italy", listOf(visit("v", "Rome", lat = 41.9, lon = 12.5)))
        val road = ArchiveRoadTripDto("r", "a", "COMPLETED", "COMPLETED", title = "Route",
            captureMode = "GPS", travelMode = "CAR", createdAt = "2022-01-02T03:04:05Z",
            trackPoints = listOf(ArchiveTrackPointDto(1, "2022-01-02T03:04:05Z", 45.0, 9.0, 5.0)))
        val encoded = writeExchange("gpx", listOf(trip), roads = listOf(road))
        val bytes = Base64.getDecoder().decode(encoded.base64)
        val xml = DocumentBuilderFactory.newNSInstance().newDocumentBuilder().parse(bytes.inputStream())
        val markers = xml.getElementsByTagNameNS("*", "wpt")
        val track = xml.getElementsByTagNameNS("*", "trkpt")
        assertEquals(1, markers.length)
        assertEquals(1, track.length)
        val marker = markers.item(0) as org.w3c.dom.Element
        assertEquals("41.9", marker.getAttribute("lat"))
        assertEquals("12.5", marker.getAttribute("lon"))
        assertEquals("Destination marker; not a recorded GPS track sample.",
            marker.getElementsByTagNameNS("*", "desc").item(0).textContent)
        val sample = track.item(0) as org.w3c.dom.Element
        assertEquals("45.0", sample.getAttribute("lat"))
        assertEquals("9.0", sample.getAttribute("lon"))
        assertEquals("2022-01-02T03:04:05Z", sample.getElementsByTagNameNS("*", "time").item(0).textContent)
    }
}
