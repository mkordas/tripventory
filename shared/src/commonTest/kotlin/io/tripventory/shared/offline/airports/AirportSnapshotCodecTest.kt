package io.tripventory.shared.offline.airports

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
        assertNull(AirportSnapshotCodec.decode("TVAP2\tv\t0\n"), "unknown format version")
        assertNull(AirportSnapshotCodec.decode(good.replace("\t2\n", "\t3\n")), "row count does not match the header")
        assertNull(AirportSnapshotCodec.decode(good.substringBeforeLast("\n").substringBeforeLast("\n") + "\n"), "a row is missing")
        assertNull(AirportSnapshotCodec.decode(good.replace("50.0", "fifty")), "latitude is not a number")
        assertNull(AirportSnapshotCodec.decode(good.replaceFirst("KRK\t", "KRK\textra\t")), "wrong field count")
        assertNull(AirportSnapshotCodec.decode(good.replaceFirst("KRK Airport", "bad\\xescape")), "unknown escape")
    }
}
