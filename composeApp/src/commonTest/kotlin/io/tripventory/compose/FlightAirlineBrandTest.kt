package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FlightAirlineBrandTest {
    private val header = "code\tfirst_year\tviewport\tfill\tfill_rule\tpath\n"
    private val row = "AF\t2009\t24\t#ff0000\tnonzero\tM0 0H24V24Z\n"
    private val brands = parseAirlineBrands(header + row)

    @Test
    fun `only supported carrier and date receive a mark`() {
        assertNotNull(airlineBrandFor(brands, "af", "AF123", "2026-03-01"))
        assertNotNull(airlineBrandFor(brands, null, "AF123", "2009-01-01"))
        assertNull(airlineBrandFor(brands, "XX", "AF123", "2026-03-01"))
        assertNull(airlineBrandFor(brands, "AF", "AF123", "2008-12-31"))
        assertNull(airlineBrandFor(brands, "AF", "AF123", null))
        assertNull(airlineBrandFor(brands, "AF", "AF123", "2026"))
        assertNull(airlineBrandFor(brands, "AF", "AF123", "2026-02-31"))
        assertNull(airlineBrandFor(brands, "AF", "AF123", "2026-03-01garbage"))
        assertNotNull(airlineBrandFor(brands, null, "AF 123", "2026-03-01T10:00"))
        assertNull(airlineBrandFor(brands, null, "AFR123", "2026-03-01"))
        assertNull(airlineBrandFor(brands, "AF", "AF123", "9999-03-01"))
    }

    @Test
    fun `explicit code wins and arbitrary flight numbers are not guessed`() {
        assertEquals("DL", airlineBrandCode("DL", "AF123"))
        assertEquals("U2", airlineBrandCode(null, "U21234"))
        assertNull(airlineBrandCode(null, "AF"))
        assertNull(airlineBrandCode("AFR", "AF123"))
        assertNull(airlineBrandCode(null, "1234"))
        assertNull(airlineBrandCode(null, "AF12345"))
    }

    @Test
    fun `multiple paths preserve color and fill rule and invalid input fails closed`() {
        val multi = parseAirlineBrands(header + row + "AF\t2009\t24\t#112233\tevenodd\tM1 1L2 2Z\n")
        assertEquals(2, multi.getValue("AF").paths.size)
        assertEquals(24, multi.getValue("AF").viewport)
        assertEquals(64, parseAirlineBrands(header + row.replace("\t24\t", "\t64\t")).getValue("AF").viewport)
        assertFailsWith<IllegalArgumentException> { parseAirlineBrands(header + row + row.replace("\t24\t", "\t64\t")) }
        assertEquals("evenodd", multi.getValue("AF").paths.last().rule)
        assertFailsWith<IllegalArgumentException> { parseAirlineBrands(header + row.replace("#ff0000", "red")) }
        assertFailsWith<IllegalArgumentException> { parseAirlineBrands(header + row + row.replace("2009", "2010")) }
    }
}
