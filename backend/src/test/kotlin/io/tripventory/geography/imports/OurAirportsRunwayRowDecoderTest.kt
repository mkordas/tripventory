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

    private fun decode() = OurAirportsRunwayRowDecoder.decode(csv, "20261224")
}
