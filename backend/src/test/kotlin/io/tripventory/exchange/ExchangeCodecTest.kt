package io.tripventory.exchange

import io.tripventory.shared.api.*
import io.tripventory.shared.domain.TravelMode
import org.junit.jupiter.api.Test
import io.tripventory.geography.application.IataHolding
import java.time.LocalDate
import java.util.UUID
import java.util.Base64
import kotlin.test.*

class ExchangeCodecTest {
    @Test fun portableExportsRespectReaderLimits() {
        val trip = read("trip.json", """{"format":"tripventory","schemaVersion":"1.1","journeys":[
            {"id":"a","title":"Transfer","legs":[{"id":"l","travelMode":"BUS"}]}
        ]}""").single()
        val leg = trip.legs.single()
        val pair = trip.copy(legs = listOf(leg, leg.copy(clientKey = "second")))
        val limit = List(1_000) { i -> pair.copy(clientKey = "journey-$i", legs = pair.legs.map { it.copy(clientKey = "$i-" + it.clientKey) }) }
        for (format in listOf("tvx", "zip")) {
            assertEquals(2_000, roundTrip(format, limit).sumOf { it.legs.size })
            assertFailsWith<IllegalArgumentException> { writeExchange(format, List(1_001) { trip.copy(clientKey = "journey-$it") }) }
            assertFailsWith<IllegalArgumentException> {
                writeExchange(format, limit.dropLast(1) + pair.copy(legs = pair.legs + leg.copy(clientKey = "third")))
            }
        }
        // Highly compressible UTF-8 data must also fit the expanded archive budget.
        assertFailsWith<IllegalArgumentException> {
            writeExchange("zip", List(1_000) { trip.copy(clientKey = "journey-$it", title = "ą".repeat(4_200)) })
        }
    }

    @Test fun visitCsvRespectsProjectedLimitsAndStandaloneIdentity() {
        val point = visit("v", "Rome", "2023-08-03", "IT", 41.9, 12.5)
        val trip = journey("Italy", listOf(point, point.copy(clientKey = "v2")))
        val limit = List(1_000) { i -> trip.copy(clientKey = "journey-$i") }
        val restored = roundTrip("csv", limit)
        assertEquals(1_000, restored.size)
        assertEquals(2_000, restored.sumOf { it.visits.size })
        assertFailsWith<IllegalArgumentException> {
            writeExchange("csv", limit + trip.copy(clientKey = "extra"))
        }
        assertFailsWith<IllegalArgumentException> {
            writeExchange("csv", limit.dropLast(1) + limit.last().copy(
                visits = trip.visits + point.copy(clientKey = "v3")))
        }
        val omitted = List(2_001) { StoryLegDraftDto("leg-$it", "BUS") }
        val one = trip.copy(clientKey = "standalone-v", visits = listOf(point))
        val grouped = trip.copy(clientKey = "grouped", legs = omitted)
        val omittedJourney = trip.copy(clientKey = "not-exported", visits = emptyList(), legs = omitted)
        val projected = roundTrip("csv", listOf(one, grouped, omittedJourney))
        assertEquals(2, projected.size)
        assertEquals(3, projected.sumOf { it.visits.size })
        assertTrue(projected.all { it.legs.isEmpty() })
        val single = projected.single { it.clientKey.startsWith("standalone-") }
        assertTrue(single.clientKey.startsWith("standalone-"))
        assertEquals("Rome", single.visits.single().rawMention)
        assertTrue(single.legs.isEmpty())
    }

    @Test fun visitCsvPreservesExplicitSingleAndPartialRanksWithoutInventingEdges() {
        val ranked = visit("v", "Rome").copy(orderRank = 7)
        val single = roundTrip("csv", listOf(journey("Italy", listOf(ranked)))).single()
        assertEquals("ORDERED", single.orderMode)
        assertEquals(7, single.visits.single().orderRank)
        assertTrue(single.orderEdges.isEmpty())
        val partial = roundTrip("csv", listOf(journey("Italy", listOf(ranked, visit("v2", "Siena"))))).single()
        assertEquals("PARTIAL", partial.orderMode)
        assertEquals(listOf(7, null), partial.visits.map { it.orderRank })
        assertTrue(partial.orderEdges.isEmpty())
    }

    @Test fun kmzMustFitItsExpandedReaderBudget() {
        val hugePoint = visit("v", "Rome", lat = 41.9, lon = 12.5).copy(rawMention = "<".repeat(LIMIT / 4))
        assertFailsWith<IllegalArgumentException> { writeExchange("kmz", listOf(journey("Italy", listOf(hugePoint)))) }
    }

    @Test fun datedLegRequiresContinuousAirportIdentity() {
        val id = UUID.randomUUID()
        val start = LocalDate.of(2021, 1, 1)
        val end = LocalDate.of(2021, 12, 31)
        val first = IataHolding(id, "ABC", "TEST", "Sample", start, start.plusMonths(6).minusDays(1), "TEST")
        val second = first.copy(validFrom = start.plusMonths(6), validTo = null)
        assertTrue(coversTvxLeg(emptyList(), id, start, end))
        assertTrue(coversTvxLeg(listOf(first), id, start, requireNotNull(first.validTo)))
        assertTrue(coversTvxLeg(listOf(first, second), id, start, end))
        assertFalse(coversTvxLeg(listOf(first), id, start.minusDays(1), start.minusDays(1)))
        assertFalse(coversTvxLeg(listOf(first), id, start, end))
        assertFalse(coversTvxLeg(listOf(first, second.copy(validFrom = start.plusMonths(6).plusDays(1))), id, start, end))
        assertFalse(coversTvxLeg(listOf(first, second.copy(airportId = UUID.randomUUID())), id, start, end))
    }

    private val italy = requireNotNull(javaClass.getResource("/exchange/italy.tvx.json")).readText()
    private fun read(name: String, data: String) = readExchange(name,data.toByteArray())
    private fun roundTrip(format: String, trips: List<StoryJourneyDraftDto>): List<StoryJourneyDraftDto> {
        val file = writeExchange(format,trips)
        return readExchange(file.name,Base64.getDecoder().decode(file.base64))
    }

    @Test fun portableTransportModeNeverSilentlyBecomesOther() {
        fun input(mode: String) = """{"format":"tripventory","schemaVersion":"1.1","journeys":[{
            "id":"a","title":"Transfer","legs":[{"id":"l","travelMode":"$mode"}]
        }]}"""
        for (mode in TravelMode.entries) {
            val parsed = read("trip.json", input(mode.name))
            assertEquals(mode.name, parsed.single().legs.single().travelMode)
            for (format in listOf("tvx", "zip")) {
                assertEquals(mode.name, roundTrip(format, parsed).single().legs.single().travelMode)
            }
        }
        assertEquals("BUS", read("trip.json", input("coach")).single().legs.single().travelMode)
        assertFailsWith<IllegalArgumentException> { read("trip.json", input("unsupported-transport")) }
        // The canonical helicopter mode is deployed; never silently accept a downgrade.
        assertEquals(TravelMode.HELICOPTER.name,
            read("trip.json", input("helicopter")).single().legs.single().travelMode)
    }

    @Test fun curatedReferencesAreSharedByVisitsAndLegs() {
        val input = """{"format":"tripventory","schemaVersion":"1.1","journeys":[{
            "id":"a","title":"Hill","visits":[{"id":"v","place":{"type":"ATTRACTION","name":"Hill","catalogueId":"curated:hill"}}],
            "legs":[{"id":"l","originLabel":"Base","destination":{"name":"Hill","catalogueId":"curated:hill","type":"ATTRACTION"}}]
        }]}"""
        val refs = mapOf("tripventory_curated_sight" to "hill")
        val trips = readExchange("trip.json", input.toByteArray()) { if (it == refs) "first" else null }
        val export = tvx(trips, mapOf("first" to refs)).toString()
        assertFalse("first" in export)
        val restored = readExchange("trip.json", export.toByteArray()) { if (it == refs) "second" else null }.single()
        assertEquals("second", restored.visits.single().geoEntityId)
        assertEquals("second", restored.legs.single().destinationGeoEntityId)
        assertEquals("Base", restored.legs.single().originLabel)
        assertFails { read("trip.json", input) }
    }

    @Test fun canonicalNamesUseTheCatalogueCharacterLimit() {
        for (name in listOf("A".repeat(201), "B".repeat(239) + "🌍")) {
            val legacy = """{"format":"tripventory","schemaVersion":"1.0","journeys":[{"id":"j","title":"Visit",
                "visits":[{"id":"v","place":{"name":"$name","geoEntityId":"local"}}]}]}"""
            assertEquals("local", read("trip.json", legacy).single().visits.single().geoEntityId)
            val transfer = """{"format":"tripventory","schemaVersion":"1.1","journeys":[{"id":"j","title":"Transfer",
                "legs":[{"id":"l","origin":{"name":"$name"},"destinationLabel":"Pier"}]}]}"""
            assertEquals(name, read("trip.json", transfer).single().legs.single().originLabel)
            assertFails { read("trip.json", transfer.replace(name, "A".repeat(241))) }
        }
    }

    @Test fun endpointConflictsAndUntrustedFlatIds() {
        val legacy = """{"format":"tripventory","schemaVersion":"1.0","journeys":[{"id":"j","title":"Transfer",
            "legs":[{"id":"l","originGeoEntityId":"untrusted","origin":{"countryCode":"IT"},"destinationLabel":"Pier"}]}]}"""
        val leg = read("trip.json", legacy).single().legs.single()
        assertNull(leg.originGeoEntityId)
        assertEquals("IT", leg.originLabel)
        assertEquals("Pier", leg.destinationLabel)
        for (invalid in listOf(
            """"catalogueId":"curated:hill","geoEntityId":"ambiguous" """,
            """"type":"CITY","iata":"ABC" """,
            """"externalIds":{"unknown":"1"} """,
            """"geometry":{"type":"Point","coordinates":[10,100]} """
        )) assertFails { read("trip.json", legacy.replace(""""countryCode":"IT" """.trim(), invalid)) }
    }

    @Test fun partialOrder() {
        for (format in listOf("tvx","zip")) {
            val j = roundTrip(format,read("italy.json",italy)).single()
            assertEquals("PARTIAL",j.orderMode)
            assertEquals(6,j.orderEdges.size)
            assertTrue(j.visits.all { it.time.rawExpression == "--08" && it.time.startsOn == null && it.orderRank == null })
            assertEquals(listOf("--07","--09"),j.legs.map { it.time?.rawExpression })
            assertEquals("PL",j.legs.first().originLabel)
            assertNull(j.legs.first().destinationLabel)
            assertEquals("PL",j.legs.last().destinationLabel)
            assertTrue(j.orderEdges.all { it.beforeKey == j.legs.first().clientKey || it.afterKey == j.legs.last().clientKey })
        }
    }

    @Test fun rejectsInvalidInput() {
        for (after in listOf("missing","out")) {
            assertFails { read("bad.json",italy.replace("\"after\": \"back\"","\"after\": \"$after\"")) }
        }
        assertFails { read("bad.json",italy.replace("\"month\": 8","\"month\": 13")) }
        assertFails { read("bad.xml","""<!DOCTYPE kml SYSTEM "file:///etc/hosts"><kml/>""") }
        assertFails { readExchange("bad.zip",pack(mapOf("x.csv" to "z".repeat(LIMIT + 1)))) }
        assertFails { read("bad.fit","invalid") }
    }

    @Test fun roundTrips() {
        val v = visit("rome","Rome, Italy","2023-08-03","IT",41.9,12.5)
        val f = StoryFlightDraftDto("f",originIata = "WAW",destinationIata = "FCO",timePrecision = "DATE_ONLY",departureDate = "2023-08-02")
        val trips = listOf(journey("Italy",listOf(v),listOf(f)))
        for (format in listOf("csv","kml","kmz","gpx","geojson","ics","zip","tvx")) {
            val j = roundTrip(format,trips).single()
            assertEquals(v.rawMention,j.visits.single().rawMention,format)
            if (format != "ics") assertEquals(41.9,j.visits.single().latitude,format)
        }
        for (format in listOf("flightmemory","openflights","zip","tvx")) {
            val flight = roundTrip(format,trips).single().flights.single()
            assertEquals("FCO",flight.destinationIata)
            assertEquals("DATE_ONLY",flight.timePrecision)
        }
    }

    @Test fun externalLocations() {
        val examples = listOf(
            "tcx" to "<TrainingCenterDatabase><Position><LatitudeDegrees>42</LatitudeDegrees><LongitudeDegrees>12</LongitudeDegrees></Position></TrainingCenterDatabase>",
            "json" to """{"semanticSegments":[{"visit":{"topCandidate":{"placeLocation":{"latLng":"42°, 12°"}}}}]}""",
            "json" to """[{"visit":{"topCandidate":{"placeLocation":"geo:42,12"}}}]""",
            "json" to """{"timelineObjects":[{"placeVisit":{"location":{"latitudeE7":420000000,"longitudeE7":120000000}}}]}""",
            "json" to """{"steps":[{"name":"City","location":{"latitude":42,"longitude":12}}]}"""
        )
        for ((extension,raw) in examples) assertEquals(42.0,read("test.$extension",raw).single().visits.single().latitude)
    }

    @Test fun portableIdsAndPartialDates() {
        val v = visit("rome","Rome").copy(geoEntityId = "local-id")
        val trips = listOf(journey("Italy",listOf(v)))
        val file = writeExchange("tvx",trips,externalIds = mapOf("local-id" to mapOf("geonames" to "3169070")))
        val data = Base64.getDecoder().decode(file.base64)
        assertFalse("local-id" in data.decodeToString())
        val result = readExchange(file.name,data) { if (it["geonames"] == "3169070") "new-id" else null }
        assertEquals("new-id",result.single().visits.single().geoEntityId)
        val window = StoryTimeDto("DATE_RANGE","WINDOW","2021-08-03","2021-08-20")
        assertNull(window.label())
        assertFails { calendar(listOf(v.copy(time = window))) }
        val duration = window.copy(semantics = "DURATION")
        assertEquals(duration,readCalendar(calendar(listOf(v.copy(time = duration)))).single().visits.single().time)
    }

    @Test fun noImplicitOrdering() {
        val csv = "journey_id,place,year,month,day,order\ni,Rome,,8,,\ni,Siena,,8,,"
        val j = read("trip.csv",csv).single()
        assertTrue(j.orderEdges.isEmpty())
        assertEquals("UNORDERED",j.orderMode)
        assertTrue(j.visits.all { it.time.rawExpression == "--08" })
        assertFails { read("bad.json",italy.replace("PARTIAL","ORDERED")) }
        assertFails { read("bad.json",italy.replace("PARTIAL","UNORDERED")) }
    }

    @Test fun validFitRecord() {
        val bytes = java.nio.ByteBuffer.allocate(35).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.put(12).put(16).putShort(0).putInt(21).put(".FIT".toByteArray())
        bytes.put(byteArrayOf(64,0,0,20,0,2,0,4,5,1,4,5,0)).putInt(1 shl 29).putInt(0)
        var crc = 0
        for (b in bytes.array().take(33)) {
            crc = crc xor (b.toInt() and 255)
            repeat(8) { crc = if (crc and 1 == 1) (crc ushr 1) xor 0xa001 else crc ushr 1 }
        }
        bytes.putShort(crc.toShort())
        assertEquals(45.0,readExchange("ride.fit",bytes.array()).single().visits.single().latitude)
    }

    @Test fun semanticsStrictBooleansCapsAndZipHardening() {
        assertEquals("POINT", date("2023-08-03").semantics)
        assertEquals("WINDOW", date("--08").semantics)
        assertFailsWith<IllegalArgumentException> {
            read("str-standalone.json", italy.replace("\"orderMode\": \"PARTIAL\",", "\"standalone\": \"true\", \"orderMode\": \"PARTIAL\","))
        }
        assertFailsWith<IllegalArgumentException> {
            read("str-approx.json", italy.replace("\"month\": 8", "\"month\": 8, \"approximate\": \"true\""))
        }
        val manyLegs = (0..2000).joinToString(",") { """{"id":"l$it","travelMode":"BUS"}""" }
        assertFailsWith<IllegalArgumentException> {
            read("too-many-legs.json", """{"format":"tripventory","schemaVersion":"1.0","journeys":[{"id":"j","title":"T","legs":[$manyLegs]}]}""")
        }
        val zipWithJunk = packBytes(mapOf(
            "__MACOSX/._trip.csv" to byteArrayOf(0, -1, -2),
            "empty.csv" to "   ".toByteArray(),
            "trip.csv" to "place,date\nRome,2023-08-03".toByteArray()
        ))
        val zipTrip = readExchange("bundle.zip", zipWithJunk).single()
        assertEquals("Rome", zipTrip.visits.single().rawMention)
        assertEquals("POINT", zipTrip.visits.single().time.semantics)

        val badUtf8Zip = packBytes(mapOf("history.tvx.json" to byteArrayOf(0x7B, 0xFF.toByte(), 0x7D)))
        assertFails { readExchange("bad-utf8.zip", badUtf8Zip) }

        val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nLOCATION:   \r\nDTSTART:20230801\r\nEND:VEVENT\r\n" +
            "BEGIN:VEVENT\r\nLOCATION:Siena\r\nDTSTART:20230802\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        assertEquals("Siena", readCalendar(ics).single().visits.single().rawMention)

        assertFailsWith<IllegalArgumentException> { writeExchange("bogus", read("italy.json", italy)) }
        assertEquals("A &amp; B", sanitizeXml("A\u0000\u000B\u001F & B"))
    }

    private fun packBytes(entries: Map<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
