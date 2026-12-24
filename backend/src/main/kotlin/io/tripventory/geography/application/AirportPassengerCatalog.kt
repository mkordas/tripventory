package io.tripventory.geography.application

import java.time.LocalDate

/**
 * What a catalogue figure counts. Never mix them: [TOTAL_PASSENGERS] is arriving plus departing passengers;
 * [ENPLANEMENTS] is departing passengers only (FAA boardings), roughly half the total (TV-1011).
 */
enum class PassengerMetric { TOTAL_PASSENGERS, ENPLANEMENTS }

/** One curated annual figure for an airport, keyed by IATA code and counted with its [metric]. */
data class AirportPassengerFigure(
    val iataCode: String,
    val passengers: Long,
    val year: Int,
    val source: String,
    val metric: PassengerMetric = PassengerMetric.TOTAL_PASSENGERS,
) {
    val hasCommercialBoardings: Boolean get() = metric == PassengerMetric.ENPLANEMENTS && passengers > 0L
    val faaSourceIdent: String? get() = AirportPassengerCatalog.faaSourceIdent(iataCode, source, year, metric)
    val eurostatIcao: String? get() = AirportPassengerCatalog.eurostatIcao(source, year)
    /** These source observations name a specific physical airport; never attach them to a code-only match. */
    val physicalIcao: String? get() = eurostatIcao ?: AirportPassengerCatalog.reviewedPhysicalIcao(iataCode, source)
}

/**
 * Parser for `catalogue/airport-passengers.tsv` (`iata<TAB>passengers<TAB>year<TAB>source<TAB>metric`, header required).
 * Every row states its metric. An airport may have one row per metric; uniqueness is per (IATA, metric).
 * Invalid rows fail loudly: a silently skipped figure would change the ranking without anyone noticing.
 */
object AirportPassengerCatalog {
    private const val SWISS_FSO = "https://dam-api.bfs.admin.ch/hub/api/dam/assets/36759630/master"

    fun reviewedPhysicalIcao(iata: String, source: String): String? =
        if (source == SWISS_FSO) when (iata) {
            "BSL" -> "LFSB"
            "LUG" -> "LSZA"
            else -> null
        } else null

    private const val FAA_CY2025 = "https://www.faa.gov/airports/planning_capacity/passenger_allcargo_stats/passenger/arp-cy2025-all-enplanements.pdf"

    // FAA location IDs are not necessarily IATA codes. This crosswalk was verified against the
    // FAA city and airport names and pinned OurAirports records; BFK is deliberately absent.
    private val faa2025DomesticIdents = setOf(
        "ADM", "AKO", "ANP", "ARA", "AST", "ATS", "AXV", "AXX", "BCE", "BGE", "BPI", "BTL",
        "CBE", "CBF", "CKM", "CLS", "CNO", "CNW", "CUB", "DNL", "DVN", "DYL", "EKX", "EMT",
        "EUF", "FFT", "FKN", "FMN",
        "GDC", "GIF", "GKT", "GLE", "GYR", "HAF", "HIE", "HQM", "HUM", "IGM", "ISQ", "IWS",
        "JVI", "LCQ", "LGC", "LWT", "LYU", "MGJ", "MIV", "MLT", "MRN", "MSC", "MXY", "MYV",
        "NOT", "OBE", "OCE", "OFK", "OLE", "ONH", "ONP", "OWA",
        "PIM", "PNX", "POC", "PTD", "RBD", "RIE", "RKH", "RMG",
        "SPA", "SPG", "SPW", "SQA", "SQV", "STE", "SUO", "SUW", "SXQ",
        "TKI", "TMA", "TOC", "TTD", "ULM", "UTO", "UVA", "VDI", "VKS", "WDR", "WMH", "YKN",
    ).associateWith { "K$it" } + mapOf(
        "CHP" to "CHP",
        "CKU" to "CKU",
        "GDC" to "KGYH",
        "JVI" to "K47N",
        "LYU" to "KELO",
        "MSC" to "KFFZ",
        "MXY" to "PAMX",
        "NOT" to "KDVO",
        "OCE" to "KOXB",
        "ONH" to "KN66",
        "PNX" to "KGYI",
        "PTD" to "PAAP",
        "RIE" to "KRPD",
        "RKH" to "KUZA",
        "SQA" to "KIZA",
        "SQV" to "KW28", // FAA Locid/GPS W28; OurAirports physical ident KW28.
        "SUO" to "KS21",
        "SXQ" to "PASX",
        "TKI" to "57A", // Tokeen Seaplane Base, AK; never KTKI (McKinney Ntl, TX / IATA DTX).
        "UTO" to "PAIM",
        "WMH" to "KBPK",
    )

    internal fun faaSourceIdent(iata: String, source: String, year: Int, metric: PassengerMetric): String? =
        if (source.substringBefore('#').substringBefore('?').equals(FAA_CY2025, ignoreCase = true)) {
            require(metric == PassengerMetric.ENPLANEMENTS) { "FAA CY2025 enplanements cannot be passenger totals" }
            require(year == 2025) { "FAA CY2025 enplanements must state year 2025" }
            requireNotNull(faa2025DomesticIdents[iata]) { "Unverified FAA CY2025 IATA identity: $iata" }
        } else null

    private const val EUROSTAT = "https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa"

    /** The canonical source query retains the exact reporting airport and observation year. */
    fun eurostatIcao(source: String, year: Int): String? {
        if (!source.startsWith(EUROSTAT)) return null
        val prefix = "$EUROSTAT?lang=EN&freq=A&unit=PAS&schedule=TOTAL&tra_meas=PAS_CRD&tra_cov=TOTAL&time=$year&rep_airp="
        require(source.startsWith(prefix)) { "Invalid Eurostat passenger source query" }
        val match = Regex("[A-Z]{2}_([A-Z]{4})").matchEntire(source.removePrefix(prefix))
        requireNotNull(match) { "Invalid Eurostat reporting airport" }
        return match.groupValues[1]
    }

    /** Annual figures may only be attached to a known dated holding when it covers the entire calendar year. */
    fun unambiguousHolding(figure: AirportPassengerFigure, holdings: List<HistoricalIataCode>): HistoricalIataCode? {
        val first = LocalDate.of(figure.year, 1, 1)
        val last = LocalDate.of(figure.year, 12, 31)
        val overlapping = holdings.filter { it.iata == figure.iataCode &&
            (it.validFrom == null || !it.validFrom.isAfter(last)) &&
            (it.validTo == null || !it.validTo.isBefore(first)) }
        return overlapping.singleOrNull()?.takeIf { it.covers(first) && it.covers(last) }
    }

    fun parse(text: String): List<AirportPassengerFigure> {
        val lines = text.lineSequence().mapIndexed { i, line -> (i + 1) to line.trimEnd('\r') }
            .filter { it.second.isNotBlank() && !it.second.startsWith("#") }.toList() // keep the real file line numbers for messages
        if (lines.isEmpty()) return emptyList()
        require(lines.first().second.split('\t') == listOf("iata", "passengers", "year", "source", "metric")) { "Unexpected airport-passengers.tsv header" }
        val seen = mutableSetOf<Pair<String, PassengerMetric>>()
        return lines.drop(1).map { (lineNo, line) ->
            val row = line.split('\t')
            require(row.size == 5) { "airport-passengers.tsv row $lineNo: expected 5 columns" }
            val iata = row[0].trim().uppercase()
            require(Regex("[A-Z0-9]{3}").matches(iata)) { "airport-passengers.tsv row $lineNo: bad IATA code" }
            require(iata !in setOf("MLH", "EAP")) { "airport-passengers.tsv row $lineNo: Basel-Mulhouse aliases must use BSL" }
            val metric = row[4].trim().let { name ->
                requireNotNull(PassengerMetric.entries.firstOrNull { it.name == name }) {
                    "airport-passengers.tsv row $lineNo: unknown metric '$name'"
                }
            }
            require(seen.add(iata to metric)) { "airport-passengers.tsv row $lineNo: duplicate $iata $metric" }
            val passengers = row[1].trim().toLongOrNull()?.takeIf { it >= 0 }
                ?: throw IllegalArgumentException("airport-passengers.tsv row $lineNo: bad passenger count")
            val year = row[2].trim().toIntOrNull()?.takeIf { it in 1990..2100 }
                ?: throw IllegalArgumentException("airport-passengers.tsv row $lineNo: bad year")
            val source = row[3].trim().also { require(it.isNotEmpty()) { "airport-passengers.tsv row $lineNo: missing source" } }
            require(passengers != 0L || Regex("https://[^\\s]+").matches(source)) {
                "airport-passengers.tsv row $lineNo: zero requires a direct source"
            }
            // The enplanement schema accepts only https sources, so the parser must reject anything else up front.
            require(metric == PassengerMetric.TOTAL_PASSENGERS || Regex("https://[^\\s]+").matches(source)) {
                "airport-passengers.tsv row $lineNo: enplanements require an https source"
            }
            eurostatIcao(source, year) // Reject malformed source identity before any database reconciliation.
            // Eurostat reports total passengers; a boarding figure must never be attached to that source.
            require(metric == PassengerMetric.TOTAL_PASSENGERS || eurostatIcao(source, year) == null) {
                "airport-passengers.tsv row $lineNo: Eurostat sources report total passengers only"
            }
            faaSourceIdent(iata, source, year, metric)
            AirportPassengerFigure(iata, passengers, year, source, metric)
        }
    }
}
