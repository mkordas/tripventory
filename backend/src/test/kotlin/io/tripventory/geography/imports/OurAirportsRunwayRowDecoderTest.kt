package io.tripventory.geography.imports

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class OurAirportsRunwayRowDecoderTest {
    private val csv = """
        id,airport_ref,airport_ident,length_ft,width_ft,surface,lighted,closed,le_ident,le_latitude_deg,le_longitude_deg,le_elevation_ft,le_heading_degT,le_displaced_threshold_ft,he_ident,he_latitude_deg,he_longitude_deg,he_elevation_ft,he_heading_degT,he_displaced_threshold_ft
        1,10,EPWA,12139,197,ASP,1,0,11,52.1657,20.9671,632,113,0,29,52.1694,20.9724,629,293,0
        2,20,SNTN,900,60,"ASP, GRS",0,1,07L,52.1087,5.1250,0,72,200,25R,52.1124,5.1378,0,252,120
        3,30,XXXX,not-a-number,invalid, ,unknown,unknown,07L,52.1,,invalid,invalid,invalid,25R,52.11,5.13,invalid,invalid,invalid
        4,40,WATR,400,40,WATER,0,0,14,0,0,0,140,0,32,0,0,0,320,0
        5,50,CLSD,4000,100,ASP,0,1,07,52.1,5.1,10,70,0,25,52.11,5.12,10,250,0
    """.trimIndent() + "\n"

    @Test
    fun decodesBothPhysicalEndsWithPairedCoordinates() {
        val row = decode()[0]

        assertEquals("1", row.rowId)
        assertEquals("EPWA", row.airportIdent)
        assertEquals(12139.0 * 0.3048, row.lengthMeters)
        assertEquals(197.0 * 0.3048, row.widthMeters)
        assertEquals("ASP", row.surface)
        assertEquals(true, row.lighted)
        assertEquals(false, row.closed)
        assertEquals("20261224", row.sourceEdition)
        assertEquals("11", row.lowEnd?.designator)
        assertEquals(52.1657, row.lowEnd?.coordinates?.latitudeDegrees)
        assertEquals(20.9671, row.lowEnd?.coordinates?.longitudeDegrees)
        assertEquals(632.0 * 0.3048, row.lowEnd?.elevationMeters)
        assertEquals(113.0, row.lowEnd?.trueHeadingDegrees)
        assertEquals(0.0, row.lowEnd?.displacedThresholdMeters)
        assertEquals("29", row.highEnd?.designator)
        assertEquals(52.1694, row.highEnd?.coordinates?.latitudeDegrees)
        assertEquals(20.9724, row.highEnd?.coordinates?.longitudeDegrees)
        assertEquals(629.0 * 0.3048, row.highEnd?.elevationMeters)
        assertEquals(293.0, row.highEnd?.trueHeadingDegrees)
        assertEquals(0.0, row.highEnd?.displacedThresholdMeters)
    }

    @Test
    fun preservesQuotedCommasAndDisplacedThresholds() {
        val row = decode()[1]

        assertEquals("ASP, GRS", row.surface)
        assertEquals("07L", row.lowEnd?.designator)
        assertEquals(200.0 * 0.3048, row.lowEnd?.displacedThresholdMeters)
        assertEquals("25R", row.highEnd?.designator)
        assertEquals(120.0 * 0.3048, row.highEnd?.displacedThresholdMeters)
    }

    @Test
    fun keepsInvalidFeetNullableAndRejectsPartialCoordinatePairs() {
        val row = decode()[2]

        assertNull(row.lengthMeters)
        assertNull(row.widthMeters)
        assertNull(row.surface)
        assertNull(row.lighted)
        assertNull(row.closed)
        assertEquals("07L", row.lowEnd?.designator)
        assertNull(row.lowEnd?.elevationMeters)
        assertNull(row.lowEnd?.trueHeadingDegrees)
        assertNull(row.lowEnd?.displacedThresholdMeters)
        assertNull(row.lowEnd?.coordinates)
        assertEquals(OurAirportsRunwayCoordinates(52.11, 5.13), row.highEnd?.coordinates)
        assertNull(row.highEnd?.elevationMeters)
        assertNull(row.highEnd?.trueHeadingDegrees)
        assertNull(row.highEnd?.displacedThresholdMeters)
    }

    @Test
    fun decodesZeroCoordinatesWaterAndClosedStatus() {
        val rows = decode()

        assertEquals(OurAirportsRunwayCoordinates(0.0, 0.0), rows[3].lowEnd?.coordinates)
        assertEquals(OurAirportsRunwayCoordinates(0.0, 0.0), rows[3].highEnd?.coordinates)
        assertEquals("WATER", rows[3].surface)
        assertEquals(false, rows[3].closed)
        assertEquals("ASP", rows[4].surface)
        assertEquals(true, rows[4].closed)
    }

    @Test
    fun requiresSourceEditionAndEveryPhysicalColumn() {
        assertThrows(IllegalArgumentException::class.java) {
            OurAirportsRunwayRowDecoder.decode(csv, " ")
        }
        val missingColumn = csv.replaceFirst("he_displaced_threshold_ft", "unexpected_column")
        val missing = assertThrows(IllegalArgumentException::class.java) {
            OurAirportsRunwayRowDecoder.decode(missingColumn, "20261224")
        }
        assertEquals("Runway CSV is missing columns: he_displaced_threshold_ft", missing.message)
    }

    @Test
    fun keepsOnlyPhysicallyValidMeasurementsWithoutLosingSignedElevation() {
        val invalid = syntheticRow(
            "length_ft" to "-1",
            "width_ft" to "0",
            "le_elevation_ft" to "-100",
            "le_displaced_threshold_ft" to "-1",
            "le_heading_degT" to "360",
            "le_latitude_deg" to "-90",
            "le_longitude_deg" to "180",
            "he_elevation_ft" to "NaN",
            "he_displaced_threshold_ft" to "Infinity",
            "he_heading_degT" to "360.01",
            "he_latitude_deg" to "90.01",
            "he_longitude_deg" to "0",
        )

        assertNull(invalid.lengthMeters)
        assertNull(invalid.widthMeters)
        assertEquals(-100.0 * 0.3048, invalid.lowEnd?.elevationMeters)
        assertNull(invalid.lowEnd?.displacedThresholdMeters)
        assertEquals(360.0, invalid.lowEnd?.trueHeadingDegrees)
        assertEquals(OurAirportsRunwayCoordinates(-90.0, 180.0), invalid.lowEnd?.coordinates)
        assertNull(invalid.highEnd?.elevationMeters)
        assertNull(invalid.highEnd?.displacedThresholdMeters)
        assertNull(invalid.highEnd?.trueHeadingDegrees)
        assertNull(invalid.highEnd?.coordinates)

        val nonFinite = syntheticRow("length_ft" to "NaN", "width_ft" to "Infinity")
        assertNull(nonFinite.lengthMeters)
        assertNull(nonFinite.widthMeters)
    }

    @Test
    fun preservesUnnamedPartialEndButDoesNotFabricateCompletelyEmptyEnd() {
        val row = syntheticRow("le_latitude_deg" to "52.1")
        assertEquals(OurAirportsRunwayEnd(null, null, null, null, null), row.lowEnd)
        assertNull(row.highEnd)

        val invalidLongitude = syntheticRow("le_latitude_deg" to "0", "le_longitude_deg" to "-180.1")
        assertEquals(OurAirportsRunwayEnd(null, null, null, null, null), invalidLongitude.lowEnd)
        val valid = syntheticRow("le_latitude_deg" to "90", "le_longitude_deg" to "-180")
        assertEquals(OurAirportsRunwayCoordinates(90.0, -180.0), valid.lowEnd?.coordinates)
    }

    @Test
    fun acceptsQuotedBomHeaderReorderedColumnsAndExactStringIds() {
        val source = syntheticCsv(
            "id" to "0007", "airport_ident" to "TEST", "length_ft" to "100",
            "le_ident" to "07L", "he_ident" to "25R",
            columns = headerColumns.reversed(),
        )
        val lines = source.trimEnd().lines()
        val quotedHeader = lines.first().split(',').joinToString(",") { "\"$it\"" }
        val bomCsv = "\uFEFF$quotedHeader\r\n${lines.last()}\r\n"
        val row = OurAirportsRunwayRowDecoder.decode(bomCsv, "edition 2026-12-24").single()
        assertEquals("0007", row.rowId)
        assertEquals("TEST", row.airportIdent)
        assertEquals("07L", row.lowEnd?.designator)
        assertEquals("25R", row.highEnd?.designator)
        assertEquals(100.0 * 0.3048, row.lengthMeters)
        assertEquals("edition 2026-12-24", row.sourceEdition)
    }

    @Test
    fun rejectsAmbiguousHeadersMalformedWidthsAndMissingIdentity() {
        val malformed = listOf(
            syntheticCsv(columns = headerColumns + " ID "),
            syntheticCsv("id" to ""),
            syntheticCsv("airport_ident" to ""),
            syntheticCsv().trimEnd().dropLast(1) + "\n",
            syntheticCsv().trimEnd() + ",unexpected\n",
        )
        for (source in malformed) {
            assertThrows(IllegalArgumentException::class.java) {
                OurAirportsRunwayRowDecoder.decode(source, "20261224")
            }
        }
        // A later bad row must not produce a partial successful edition.
        val firstValid = syntheticCsv()
        val invalidSecond = syntheticCsv("airport_ident" to "").lines()[1]
        assertThrows(IllegalArgumentException::class.java) {
            OurAirportsRunwayRowDecoder.decode(firstValid + invalidSecond + "\n", "20261224")
        }
    }

    private val headerColumns get() = csv.lineSequence().first().split(',')

    private fun syntheticCsv(vararg values: Pair<String, String>, columns: List<String> = headerColumns): String {
        val cells = mapOf("id" to "1", "airport_ident" to "TEST") + values
        return columns.joinToString(",") + "\n" + columns.joinToString(",") { cells[it].orEmpty() } + "\n"
    }

    private fun syntheticRow(vararg values: Pair<String, String>) =
        OurAirportsRunwayRowDecoder.decode(syntheticCsv(*values), "20261224").single()

    private fun decode() = OurAirportsRunwayRowDecoder.decode(csv, "20261224")
}
