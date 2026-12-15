package io.tripventory.compose

internal const val AIRLINE_NAME_PACK = "files/catalogue/airline-name-exceptions.tsv"

internal data class MarketCarrier(val iata: String, val icao: String, val name: String, val from: Int?, val target: String)
internal data class AirlineNameExceptions(
    val legacy: Map<String, String>, val market: List<MarketCarrier>, val historical: List<HistoricalCarrier>
)

/** Exact aliases/name-only and historical records. Matching labels and market rows reuse identity fields. */
internal fun parseAirlineNameExceptions(raw: String, identities: List<AirlineIdentity> = emptyList()): AirlineNameExceptions {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "kind\tcode\ticao\tname\tfrom\tthrough_or_target")
    val iataPattern = Regex("[A-Z0-9]{2}")
    val icaoPattern = Regex("[A-Z]{3}")
    val legacy = linkedMapOf<String, String>()
    val market = mutableListOf<MarketCarrier>()
    val historical = mutableListOf<HistoricalCarrier>()
    fun addLegacy(code: String, name: String) {
        require((iataPattern.matches(code) || icaoPattern.matches(code)) && legacy.put(code, name) == null)
    }
    identities.forEach { identity ->
        if ('I' in identity.legacyCodes) addLegacy(identity.iata, identity.name)
        if ('C' in identity.legacyCodes) addLegacy(identity.icao, identity.name)
        if (identity.marketMember) market.add(MarketCarrier(identity.iata, identity.icao, identity.name, identity.founded, ""))
    }
    lines.drop(1).forEach { line ->
        val f = line.split('\t')
        require(f.size == 6 && f[3].isNotBlank())
        when (f[0]) {
            "L" -> {
                require(f[2].isEmpty() && f[4].isEmpty() && f[5].isEmpty())
                addLegacy(f[1], f[3])
            }
            "M" -> {
                require((f[1].isEmpty() || iataPattern.matches(f[1])) && icaoPattern.matches(f[2]))
                val start = f[4].takeIf(String::isNotEmpty)?.toInt()?.also { require(it in 1900..2200) }
                require(f[5].isEmpty() || Regex("[a-z0-9-]+").matches(f[5]))
                market.add(MarketCarrier(f[1], f[2], f[3], start, f[5]))
            }
            "H" -> {
                require(iataPattern.matches(f[1]) && icaoPattern.matches(f[2]))
                val end = requireNotNull(airlineDepartureDate(f[5].takeIf { it.length == 10 }))
                val start = f[4].toInt()
                require(start in 1900..end.year)
                historical.add(HistoricalCarrier(f[1], f[2], f[3], start, end))
            }
            else -> error("Unknown airline name record")
        }
    }
    require(market.map { it.icao }.distinct().size == market.size)
    val marketIata = market.map { it.iata }.filter { it.isNotEmpty() }
    require(marketIata.distinct().size == marketIata.size)
    require(historical.map { it.icao }.distinct().size == historical.size)
    return AirlineNameExceptions(legacy, market, historical)
}
