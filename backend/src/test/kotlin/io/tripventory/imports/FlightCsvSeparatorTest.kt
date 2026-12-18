package io.tripventory.imports

import io.tripventory.imports.domain.Rfc4180Parser
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FlightCsvSeparatorTest {
    @Test
    fun semicolonExport() {
        val header = "\uFEFF\"Date\";From;To;Flight_Number;Notes\r\n"
        val row = "2019-05-09;FRA;KRK;;\"one; two, three\n\"\"four\"\"\""
        val records = Rfc4180Parser.parseFlightLog(header + row)
        assertEquals(header, records.first().original)
        assertEquals(row, records.last().original)
        assertEquals(2, records.size)
        assertEquals(listOf("2019-05-09", "FRA", "KRK", "", "one; two, three\n\"four\""), records.last().values)
    }

    @Test
    fun commaExport() {
        val csv = "Date,From,To,Flight_Number,Notes\n2019-05-09,FRA,KRK,,one;two;three"
        assertEquals(Rfc4180Parser.parse(csv), Rfc4180Parser.parseFlightLog(csv))
        assertEquals(listOf("a;b"), Rfc4180Parser.parse("a;b").single().values)
    }

    @Test
    fun invalidQuotes() {
        assertFailsWith<IllegalArgumentException> {
            Rfc4180Parser.parseFlightLog("Date;From;To;Flight_Number\n2019-05-09;FRA;KRK;\"LH1363")
        }
    }
}
