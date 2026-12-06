package io.tripventory.geography.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.charset.StandardCharsets

class AirportPassengerCatalogTest {
    private val header = "iata\tpassengers\tyear\tsource\n"

    @Test
    fun headerOnlyFileYieldsNoFigures() {
        assertTrue(AirportPassengerCatalog.parse(header).isEmpty())
    }

    @Test
    fun parsesValidRows() {
        val rows = AirportPassengerCatalog.parse(header + "atl\t104000000\t2023\tsynthetic test\n")
        assertEquals(listOf(AirportPassengerFigure("ATL", 104_000_000, 2023, "synthetic test")), rows)
    }

    @Test
    fun rejectsBadRows() {
        listOf("AT\t1\t2023\ts", "ATL\t0\t2023\ts", "ATL\tx\t2023\ts", "ATL\t5\t1800\ts", "ATL\t5\t2023\t", "ATL\t5\t2023")
            .forEach { row -> assertThrows<IllegalArgumentException>(row) { AirportPassengerCatalog.parse(header + row + "\n") } }
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(header + "ATL\t5\t2023\ts\nATL\t6\t2023\ts\n") }
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse("code\tn\n") }
    }

    @Test
    fun errorsReportTheRealFileLineEvenWithCommentsAndBlanks() {
        val text = "# source: synthetic\n\n" + header + "# note\nATL\t5\t2023\ts\nBAD\t0\t2023\ts\n"
        val error = assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(text) }
        assertTrue(error.message!!.contains("row 6"), error.message)
    }

    @Test
    fun shippedCatalogueFileParses() {
        val text = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!.readBytes().toString(StandardCharsets.UTF_8)
        AirportPassengerCatalog.parse(text)
    }
}
