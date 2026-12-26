package io.tripventory.exchange

import io.tripventory.shared.api.*
import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.test.*

class ExchangeCodecTest {
    private val italy = requireNotNull(javaClass.getResource("/exchange/italy.tvx.json")).readText()
    private fun read(name: String, data: String) = readExchange(name,data.toByteArray())
    private fun roundTrip(format: String, trips: List<StoryJourneyDraftDto>): List<StoryJourneyDraftDto> {
        val file = writeExchange(format,trips)
        return readExchange(file.name,Base64.getDecoder().decode(file.base64))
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
}
