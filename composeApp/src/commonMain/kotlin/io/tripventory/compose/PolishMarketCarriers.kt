package io.tripventory.compose

internal data class MarketCarrier(val iata: String, val icao: String, val name: String, val from: Int?, val target: String)

/** Active Poland-market identities and group artwork aliases; absence of an IATA code is legitimate. */
internal fun parseMarketCarriers(raw: String): List<MarketCarrier> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "iata\ticao\tname\tfrom\ttarget")
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 5 && (f[0].isEmpty() || Regex("[A-Z0-9]{2}").matches(f[0])) &&
            Regex("[A-Z]{3}").matches(f[1]) && f[2].isNotBlank())
        val from = f[3].takeIf(String::isNotEmpty)?.toInt()?.also { require(it in 1900..2200) }
        require(f[4].isEmpty() || Regex("[a-z0-9-]+").matches(f[4]))
        MarketCarrier(f[0], f[1], f[2], from, f[4])
    }
    require(rows.map { it.icao }.distinct().size == rows.size)
    require(rows.filter { it.iata.isNotEmpty() }.map { it.iata }.distinct().size == rows.count { it.iata.isNotEmpty() })
    return rows
}
