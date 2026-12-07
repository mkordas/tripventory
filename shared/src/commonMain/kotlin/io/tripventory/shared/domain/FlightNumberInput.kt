package io.tripventory.shared.domain

/**
 * The first add-flight box takes either an origin airport or a flight number. A flight number is an airline designator (two
 * letters/digits) followed by two to four digits and an optional suffix letter, for example `LH1363` or `DS 1283`. Airport
 * names, cities and three-letter IATA codes never match, so they keep the airport flow.
 */
object FlightNumberInput {
    private val pattern = Regex("[A-Z0-9]{2}[0-9]{2,4}[A-Z]?")

    fun normalize(raw: String): String = raw.filterNot(Char::isWhitespace).uppercase()

    fun isFlightNumber(raw: String): Boolean = pattern.matches(normalize(raw))
}
