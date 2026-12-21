package io.tripventory.geography.imports

import io.tripventory.imports.domain.Rfc4180Parser
import io.tripventory.geography.application.AirportPassengerCatalog
import io.tripventory.geography.application.AirportVaultCatalog
import io.tripventory.geography.application.HistoricalIataCodeCatalog
import io.tripventory.geography.application.PassengerMetric

/**
 * Keeps the commercial and scheduled-service airports of an OurAirports `airports.csv` and drops everything else
 * (heliports, seaplane bases, balloonports, unlisted closed airports and unscheduled small fields). Reviewed former civil fields are retained for dated
 * flights only. Header row and upstream classifications are kept.
 *
 * The full dump has about 86,000 rows; the local demo only needs the airports a traveller can actually fly through.
 */
object OurAirportsCommercialFilter {
    private val commercialTypes = setOf("large_airport", "medium_airport")

    private fun read(path: String) = requireNotNull(javaClass.classLoader.getResourceAsStream("catalogue/$path"))
        .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private val lineage by lazy { HistoricalIataCodeCatalog.parse(read("airport-historical-codes.tsv")) }
    private val historicAirports by lazy {
        val vault = AirportVaultCatalog.parse(read("airport-historic-vault.tsv")).map { it.ident to it.name }
        vault + lineage.filter { it.lifecycle == "CLOSED" }.map { it.ident to it.name }
    }

    private val formerCivilIdents by lazy {
        lineage.filter { it.lifecycle == "ANY" && it.validTo != null }.mapNotNull { it.ident }.toSet()
    }

    /** Do not infer this exception from a name, GPS alias, or an active lineage holder. */
    internal fun isFormerCivilReference(ident: String, type: String, scheduledService: String): Boolean =
        type.equals("small_airport", true) && scheduledService.equals("no", true) && ident.uppercase() in formerCivilIdents

    /** IATA codes with a verified commercial enplanement count (FAA CY reporting year), from the reviewed catalogue. */
    private val verifiedEnplanementIata by lazy {
        AirportPassengerCatalog.parse(read("airport-passengers.tsv"))
            .filter { it.metric == PassengerMetric.ENPLANEMENTS && it.passengers > 0L }
            .associateBy { it.iataCode }
    }

    /**
     * A small airport that OurAirports leaves unscheduled still counts as commercial when a reviewed source records
     * verified commercial enplanements for its IATA code. The code must be unique in the whole CSV, so admitting the row
     * cannot strip the IATA code from an existing airport in the importer's duplicate check.
     */
    internal fun hasVerifiedCommercialTraffic(type: String, iata: String, ident: String, iataUniqueInCsv: Boolean): Boolean {
        if (!type.equals("small_airport", true) || !iataUniqueInCsv) return false
        val figure = verifiedEnplanementIata[iata.uppercase()] ?: return false
        return figure.faaSourceIdent?.equals(ident, ignoreCase = true) ?: true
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
        val iataIndex = header.indexOf("iata_code")
        require(typeIndex >= 0 && scheduledIndex >= 0) { "Airport CSV is missing the type or scheduled_service column" }
        val iataCounts = if (iataIndex < 0) emptyMap() else records.drop(1)
            .mapNotNull { it.values.getOrNull(iataIndex)?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }
            .groupingBy { it }.eachCount()

        val out = StringBuilder()
        out.append(records.first().values.toCsvLine())
        records.drop(1).forEach { row ->
            val type = row.values.getOrNull(typeIndex)?.trim()?.lowercase().orEmpty()
            val scheduled = row.values.getOrNull(scheduledIndex)?.trim()?.equals("yes", ignoreCase = true) == true
            val iata = row.values.getOrNull(iataIndex)?.trim()?.uppercase().orEmpty()
            val ident = row.values.getOrNull(identIndex)?.trim().orEmpty()
            val verifiedTraffic = hasVerifiedCommercialTraffic(type, iata, ident, iataCounts[iata] == 1)
            val historic = type == "closed" && historicAirports.any { (ident, name) ->
                (ident != null && (ident.equals(row.values.getOrNull(identIndex)?.trim(), true) ||
                    ident.equals(row.values.getOrNull(gpsIndex)?.trim(), true))) ||
                    name.equals(row.values.getOrNull(nameIndex)?.trim(), true)
            }
            val formerCivil = isFormerCivilReference(
                row.values.getOrNull(identIndex)?.trim().orEmpty(),
                type,
                row.values.getOrNull(scheduledIndex)?.trim().orEmpty()
            )
            val keep = historic || formerCivil || type in commercialTypes || (scheduled && type == "small_airport") || verifiedTraffic
            if (keep) out.append(row.values.toCsvLine())
        }
        require(out.count { it == '\n' } > 1) { "No commercial or scheduled-service airports found in the airport CSV (is the file complete?)" }
        return out.toString()
    }

    private fun List<String>.toCsvLine(): String =
        joinToString(separator = ",", postfix = "\n") { "\"" + it.replace("\"", "\"\"") + "\"" }
}
