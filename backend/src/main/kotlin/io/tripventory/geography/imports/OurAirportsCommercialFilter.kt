package io.tripventory.geography.imports

import io.tripventory.imports.domain.Rfc4180Parser
import io.tripventory.geography.application.AirportVaultCatalog
import io.tripventory.geography.application.HistoricalIataCodeCatalog

/**
 * Keeps the commercial and scheduled-service airports of an OurAirports `airports.csv` and drops everything else
 * (heliports, seaplane bases, balloonports, unlisted closed airports and unscheduled small fields). Header row is kept.
 *
 * The full dump has about 86,000 rows; the local demo only needs the airports a traveller can actually fly through.
 */
object OurAirportsCommercialFilter {
    private val commercialTypes = setOf("large_airport", "medium_airport")

    private val historicAirports by lazy {
        fun read(path: String) = requireNotNull(javaClass.classLoader.getResourceAsStream("catalogue/$path"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val vault = AirportVaultCatalog.parse(read("airport-historic-vault.tsv")).map { it.ident to it.name }
        val lineage = HistoricalIataCodeCatalog.parse(read("airport-historical-codes.tsv"))
            .filter { it.lifecycle == "CLOSED" }.map { it.ident to it.name }
        vault + lineage
    }

    fun commercialAirportsCsv(csv: String): String {
        val records = Rfc4180Parser.parse(csv)
        require(records.isNotEmpty()) { "Airport CSV is empty" }
        val header = records.first().values.map { it.trim().lowercase() }
        val identIndex = header.indexOf("ident")
        val nameIndex = header.indexOf("name")
        val gpsIndex = header.indexOf("gps_code")
        val typeIndex = header.indexOf("type")
        val scheduledIndex = header.indexOf("scheduled_service")
        require(typeIndex >= 0 && scheduledIndex >= 0) { "Airport CSV is missing the type or scheduled_service column" }

        val out = StringBuilder()
        out.append(records.first().values.toCsvLine())
        records.drop(1).forEach { row ->
            val type = row.values.getOrNull(typeIndex)?.trim()?.lowercase().orEmpty()
            val scheduled = row.values.getOrNull(scheduledIndex)?.trim()?.equals("yes", ignoreCase = true) == true
            val historic = type == "closed" && historicAirports.any { (ident, name) ->
                (ident != null && (ident.equals(row.values.getOrNull(identIndex)?.trim(), true) ||
                    ident.equals(row.values.getOrNull(gpsIndex)?.trim(), true))) ||
                    name.equals(row.values.getOrNull(nameIndex)?.trim(), true)
            }
            val keep = historic || (type != "closed" && (type in commercialTypes || (scheduled && type == "small_airport")))
            if (keep) out.append(row.values.toCsvLine())
        }
        require(out.count { it == '\n' } > 1) { "No commercial or scheduled-service airports found in the airport CSV (is the file complete?)" }
        return out.toString()
    }

    private fun List<String>.toCsvLine(): String =
        joinToString(separator = ",", postfix = "\n") { "\"" + it.replace("\"", "\"\"") + "\"" }
}
