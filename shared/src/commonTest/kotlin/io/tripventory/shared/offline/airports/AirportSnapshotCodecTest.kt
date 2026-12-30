package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.resources.AttributedCatalogueText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AirportSnapshotCodecTest {
    @Test
    fun `round trip keeps every field including nulls, separators and unicode`() {
        val original = snapshot(
            "v1",
            airport("KRK", name = "Kraków John Paul II", city = "Kraków", country = "Poland", icao = "EPKK", lat = 50.0777, lon = 19.7848),
            airport("XXX", name = "Tab\there\nnew line \\ backslash \\N and \r CR", city = null, country = "", lat = null, lon = null, zone = null),
            airport("NRT", name = "成田国際空港", city = "成田", status = "CLOSED", lat = -35.5, lon = -179.999999)
        )

        val decoded = AirportSnapshotCodec.decode(AirportSnapshotCodec.encode(original))

        assertEquals(original, decoded)
    }

    @Test
    fun `empty snapshot round trips`() {
        assertEquals(snapshot("empty"), AirportSnapshotCodec.decode(AirportSnapshotCodec.encode(snapshot("empty"))))
    }

    @Test
    fun `encoding is deterministic`() {
        val s = snapshot("v", airport("KRK", city = "Kraków"), airport("FRA"))
        assertEquals(AirportSnapshotCodec.encode(s), AirportSnapshotCodec.encode(s))
    }

    @Test
    fun `malformed input is rejected as a whole instead of partially decoded`() {
        val good = AirportSnapshotCodec.encode(snapshot("v", airport("KRK"), airport("FRA")))
        assertNotNull(AirportSnapshotCodec.decode(good))

        assertNull(AirportSnapshotCodec.decode(""))
        assertNull(AirportSnapshotCodec.decode("TVAP9\tv\t0\n"), "unknown format version")
        assertNull(AirportSnapshotCodec.decode(good.replaceFirst("\tv\t2\t", "\tv\t3\t")), "row count does not match the header")
        assertNull(AirportSnapshotCodec.decode(good.substringBeforeLast("\n").substringBeforeLast("\n") + "\n"), "a row is missing")
        assertNull(AirportSnapshotCodec.decode(good.replace("50.0", "fifty")), "latitude is not a number")
        assertNull(AirportSnapshotCodec.decode(good.replaceFirst("KRK\t", "KRK\textra\t")), "wrong field count")
        assertNull(AirportSnapshotCodec.decode(good.replaceFirst("KRK Airport", "bad\\xescape")), "unknown escape")
    }

    @Test
    fun `TVAP5 round trips rarity v2 and elevation fields`() {
        val a = airport("KRK").copy(
            rarityTier = "EPIC", isVaulted = true, aviationTraits = listOf("HIGH_ELEVATION", "SHORT_RUNWAY"),
            rarityExplanation = "VAULTED_HISTORIC", elevationMeters = 4061
        )
        val text = AirportSnapshotCodec.encode(snapshot("v4", a, airport("FRA")))
        assertEquals("TVAP5", text.substringBefore('\t'))
        assertEquals(snapshot("v4", a, airport("FRA")), AirportSnapshotCodec.decode(text))
    }

    @Test
    fun `TVAP3, TVAP2 and TVAP1 copies stay readable with default newer fields`() {
        val v3 = "TVAP3\tv\t1\nid\tKRK\t\\N\tKrakow\t\\N\t\\N\t50.0\t19.0\t\\N\tACTIVE\t100000\t2023\tRARE\t0\tHIGH_ELEVATION\tPASSENGER_BAND\n"
        val d3 = AirportSnapshotCodec.decode(v3)!!.airports.single()
        assertEquals("RARE", d3.rarityTier)
        assertNull(d3.elevationMeters)
        val v2 = "TVAP2\tv\t1\nid\tKRK\t\\N\tKrakow\t\\N\t\\N\t50.0\t19.0\t\\N\tACTIVE\t100000\t2023\n"
        val d2 = AirportSnapshotCodec.decode(v2)!!.airports.single()
        assertEquals(100_000L, d2.annualPassengers)
        assertNull(d2.rarityTier)
        assertEquals(emptyList(), d2.aviationTraits)
        assertNull(d2.elevationMeters)
        val v1 = "TVAP1\tv\t1\nid\tKRK\t\\N\tKrakow\t\\N\t\\N\t50.0\t19.0\t\\N\tACTIVE\n"
        assertNull(AirportSnapshotCodec.decode(v1)!!.airports.single().annualPassengers)
    }

    @Test
    fun `a bad vaulted flag or elevation rejects the copy`() {
        val text = AirportSnapshotCodec.encode(snapshot("v", airport("KRK").copy(elevationMeters = 241)))
        assertNull(AirportSnapshotCodec.decode(text.replace("\t0\t", "\t2\t")))
        assertNull(AirportSnapshotCodec.decode(text.replace("\t241\t", "\thigh\t")))
    }

    @Test
    fun `a published score and a missing score both round trip`() {
        val score = PublishedSightScore(
            SightScore(
                930, 920, 1000, 940, 950, rationale = "Synthetic\trationale\nwith \\ separators",
                source = "https://example.org/changi", status = SightScoreStatus.REVIEWED, methodology = "0.4",
                publicExplanations = mapOf("en" to AttributedCatalogueText("Synthetic explanation", "en"))
            ),
            rank = 1, ordinal = 1, rankedCount = 168, reviewedOn = "2026-12-01"
        )
        val original = snapshot("s", airport("SIN").copy(score = score), airport("KRK")).copy(publishedScoresAvailable = true)

        assertEquals(original, AirportSnapshotCodec.decode(AirportSnapshotCodec.encode(original)))
    }

    @Test
    fun `a TVAP4 copy without scores stays readable`() {
        val v4 = "TVAP4\tv\t1\nid\tKRK\t\\N\tKrakow\t\\N\t\\N\t50.0\t19.0\t\\N\tACTIVE\t\\N\t\\N\t\\N\t0\t\t\\N\t241\n"
        val decoded = AirportSnapshotCodec.decode(v4)!!.airports.single()
        assertEquals(241, decoded.elevationMeters)
        assertNull(decoded.score)
    }

    @Test
    fun `only an explicit coverage marker can explain no rating`() {
        val known = snapshot("v", airport("KRK")).copy(publishedScoresAvailable = true)
        val current = AirportSnapshotCodec.encode(known)
        assertEquals(known, AirportSnapshotCodec.decode(current))
        val unknown = current.replaceFirst("\tv\t1\t1\n", "\tv\t1\t0\n")
        assertEquals(false, AirportSnapshotCodec.decode(unknown)!!.publishedScoresAvailable)
        val unmarked = current.replaceFirst("\tv\t1\t1\n", "\tv\t1\n")
        assertEquals(false, AirportSnapshotCodec.decode(unmarked)!!.publishedScoresAvailable)
        assertEquals(false, AirportSnapshotCodec.isCurrentFormat(unmarked))
        assertEquals(true, AirportSnapshotCodec.isCurrentFormat(current))
        assertNull(AirportSnapshotCodec.decode(current.replaceFirst("\tv\t1\t1\n", "\tv\t1\t2\n")))
        val row = current.lineSequence().drop(1).first().split('\t')
        for ((format, columns) in listOf("TVAP1" to 10, "TVAP2" to 12, "TVAP3" to 16, "TVAP4" to 17)) {
            val legacy = "$format\tv\t1\n" + row.take(columns).joinToString("\t") + "\n"
            assertEquals(false, AirportSnapshotCodec.decode(legacy)!!.publishedScoresAvailable, format)
            assertEquals(false, AirportSnapshotCodec.isCurrentFormat(legacy))
        }
    }

    @Test
    fun `a damaged score rejects the copy`() {
        val text = AirportSnapshotCodec.encode(snapshot("v", airport("KRK")))
        assertNull(AirportSnapshotCodec.decode(text.removeSuffix("\\N\n") + "{\n"))
    }
}
