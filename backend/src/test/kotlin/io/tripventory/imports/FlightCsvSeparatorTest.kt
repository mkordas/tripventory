package io.tripventory.imports

import io.tripventory.imports.domain.CsvSchema
import io.tripventory.imports.domain.CsvSchemaDetector
import io.tripventory.imports.domain.Rfc4180Parser
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.util.stream.Stream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FlightCsvSeparatorTest {

    @ParameterizedTest(name = "{0}, layout {1}, separator {2}, line ending {3}")
    @MethodSource("supportedLayouts")
    fun `supported layouts with both separators`(schema: CsvSchema, headers: List<String>, separator: Char, lineEnding: String) {
        val newline = if (lineEnding == "CRLF") "\r\n" else "\n"
        val header = headers.joinToString(separator.toString()) { "\"$it\"" }
        val row = headers.indices.joinToString(separator.toString()) { "value$it" } + separator
        val records = Rfc4180Parser.parseFlightLog("\uFEFF$newline$newline$header$newline$row")
        assertEquals(schema, CsvSchemaDetector.detect(records.first().values))
        assertEquals(headers, records.first().values)
        assertEquals(headers.indices.map { "value$it" } + "", records.last().values)
        assertEquals(3, records.first().rowNumber)
    }

    @Test
    fun `comma header with semicolon in extra column`() {
        val csv = "Date,From,To,Flight_Number,\"Notes;Extra\"\n2019-05-09,FRA,KRK,LH1363,one;two"
        assertEquals(Rfc4180Parser.parse(csv), Rfc4180Parser.parseFlightLog(csv))
    }

    @Test
    fun `ambiguous header retains comma precedence`() {
        val csv = "Date,From,To,Flight_Number,Extra;Date;From;To;Flight_Number;Extra\n2019-05-09,FRA,KRK,LH1363,notes"
        val comma = Rfc4180Parser.parse(csv)
        val semicolonHeader = csv.substringBefore('\n').split(';')
        assertEquals(CsvSchema.OPENFLIGHTS, CsvSchemaDetector.detect(comma.first().values))
        assertEquals(CsvSchema.OPENFLIGHTS, CsvSchemaDetector.detect(semicolonHeader))
        assertEquals(comma, Rfc4180Parser.parseFlightLog(csv))
    }

    @Test
    fun `semicolon export`() {
        val header = "\uFEFF\"Date\";From;To;Flight_Number;Notes\r\n"
        val row = "2019-05-09;FRA;KRK;;\"one; two, three\n\"\"four\"\"\""
        val records = Rfc4180Parser.parseFlightLog(header + row)
        assertEquals(header, records.first().original)
        assertEquals(row, records.last().original)
        assertEquals(2, records.size)
        assertEquals(listOf("2019-05-09", "FRA", "KRK", "", "one; two, three\n\"four\""), records.last().values)
    }

    @Test
    fun `comma export`() {
        val csv = "Date,From,To,Flight_Number,Notes\n2019-05-09,FRA,KRK,,one;two;three"
        assertEquals(Rfc4180Parser.parse(csv), Rfc4180Parser.parseFlightLog(csv))
        assertEquals(listOf("a;b"), Rfc4180Parser.parse("a;b").single().values)
    }

    @Test
    fun `invalid quotes`() {
        assertFailsWith<IllegalArgumentException> {
            Rfc4180Parser.parseFlightLog("Date;From;To;Flight_Number\n2019-05-09;FRA;KRK;\"LH1363")
        }
    }

    companion object {
        @JvmStatic
        fun supportedLayouts(): Stream<Arguments> {
            val layouts = listOf(
                CsvSchema.NATIVE to CsvSchemaDetector.nativeHeaders,
                CsvSchema.OPENFLIGHTS to listOf("Date", "From", "To", "Flight_Number"),
                CsvSchema.MYFLIGHTRADAR24 to listOf("Date", "Flight number", "From", "To", "Dep time", "Arr time"),
                CsvSchema.FLIGHTY to listOf("Date", "Airline", "Flight", "From", "To", "Gate departure (scheduled)", "Gate arrival (scheduled)"),
                CsvSchema.APP_IN_THE_AIR to listOf("From", "To", "Departure date"),
                CsvSchema.APP_IN_THE_AIR to listOf("Origin", "Destination", "Departure date"),
                CsvSchema.APP_IN_THE_AIR to listOf("Airline", "Flight", "From", "To", "Departure", "Arrival")
            )
            return layouts.flatMap { (schema, headers) ->
                listOf(',', ';').flatMap { separator ->
                    listOf("LF", "CRLF").map { lineEnding -> Arguments.of(schema, headers, separator, lineEnding) }
                }
            }.stream()
        }
    }
}
