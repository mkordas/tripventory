package io.tripventory.aviation.infrastructure.opensky

import java.io.InputStream

/**
 * Maps passenger IATA flight numbers (e.g. `LO3004`, `LH0400`) to ATC ICAO callsign candidates
 * (e.g. `LOT3004`, `DLH0400`, `DLH400`) using the bundled `catalogue/airlines.tsv` dataset.
 */
class AirlineIcaoLookup internal constructor(
    private val iataToIcao: Map<String, List<String>>
) {
    /**
     * Returns normalized candidate callsigns for [flightNumber] ordered by likelihood.
     * Active airlines are ordered ahead of historical entries with a reused IATA designator.
     */
    fun candidateCallsigns(flightNumber: String): Set<String> {
        val normalized = flightNumber.trim().uppercase().replace(WHITESPACE_OR_HYPHEN, "")
        if (normalized.isEmpty()) return emptySet()

        val candidates = LinkedHashSet<String>()
        val match = IATA_FLIGHT_PATTERN.matchEntire(normalized)
        if (match != null) {
            val carrier = match.groupValues[1]
            val number = match.groupValues[2]
            val stripped = stripLeadingZeros(number)
            for (icao in iataToIcao[carrier].orEmpty()) {
                candidates.add(icao + number)
                if (stripped != number) {
                    candidates.add(icao + stripped)
                }
            }
        }
        candidates.add(normalized)
        return candidates
    }

    private fun stripLeadingZeros(number: String): String {
        val digitEnd = number.indexOfFirst { !it.isDigit() }.let { if (it < 0) number.length else it }
        val digits = number.substring(0, digitEnd).trimStart('0').ifEmpty { "0" }
        return digits + number.substring(digitEnd)
    }

    companion object {
        private const val CATALOGUE_RESOURCE = "catalogue/airlines.tsv"
        private val WHITESPACE_OR_HYPHEN = Regex("[\\s-]+")
        private val IATA_FLIGHT_PATTERN = Regex("^([A-Z0-9]{2})(\\d+[A-Z]?)$")

        fun fromClasspath(): AirlineIcaoLookup {
            val stream = AirlineIcaoLookup::class.java.classLoader.getResourceAsStream(CATALOGUE_RESOURCE)
                ?: error("Missing required airline catalogue resource: $CATALOGUE_RESOURCE")
            return stream.use { fromStream(it) }
        }

        internal fun fromStream(input: InputStream): AirlineIcaoLookup {
            val active = LinkedHashMap<String, LinkedHashSet<String>>()
            val historical = LinkedHashMap<String, LinkedHashSet<String>>()
            var sawHeader = false

            input.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (rawLine in lines) {
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith('#')) continue
                    if (!sawHeader && line.startsWith("icao\t")) {
                        sawHeader = true
                        continue
                    }
                    sawHeader = true
                    val cols = line.split('\t')
                    if (cols.size < 6) continue
                    val icao = cols[0].trim().uppercase()
                    val iata = cols[1].trim().uppercase()
                    val activeTo = cols[5].trim()
                    if (icao.length != 3 || iata.length != 2) continue
                    val target = if (activeTo.isEmpty()) active else historical
                    target.getOrPut(iata) { LinkedHashSet() }.add(icao)
                }
            }

            val merged = LinkedHashMap<String, List<String>>()
            val allKeys = LinkedHashSet<String>().apply {
                addAll(active.keys)
                addAll(historical.keys)
            }
            for (iata in allKeys) {
                val ordered = LinkedHashSet<String>()
                active[iata]?.let(ordered::addAll)
                historical[iata]?.let(ordered::addAll)
                merged[iata] = ordered.toList()
            }
            return AirlineIcaoLookup(merged)
        }
    }
}
