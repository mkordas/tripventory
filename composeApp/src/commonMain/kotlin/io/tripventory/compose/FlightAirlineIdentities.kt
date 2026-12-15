package io.tripventory.compose

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

internal const val AIRLINE_IDENTITY_PACK = "files/catalogue/airline-brand-identities.tsv"
internal const val AIRLINE_RASTER_PACK = "files/catalogue/airline-brand-rasters.tsv"

private val iataPattern = Regex("[A-Z0-9]{2}")
private val icaoPattern = Regex("[A-Z]{3}")
private val numberedFlight = Regex("([A-Z0-9]{2}|[A-Z]{3})\\s*[0-9]{1,4}[A-Z]?")
private val slugPattern = Regex("[a-z0-9-]+")
private val shaPattern = Regex("[0-9a-f]{40}")

private fun validDesignator(value: String): Boolean =
    (iataPattern.matches(value) && value.any { it in 'A'..'Z' }) || icaoPattern.matches(value)

/** One code for the flight label and mark. An explicit unknown code must not guess from a different flight number. */
internal fun airlineBrandCode(carrierCode: String?, flightNumber: String): String? {
    val explicit = carrierCode?.trim()?.uppercase()
    if (!explicit.isNullOrEmpty()) return explicit.takeIf(::validDesignator)
    return numberedFlight.matchEntire(flightNumber.trim().uppercase())?.groupValues?.get(1)
        ?.takeIf(::validDesignator)
}

internal fun airlineDepartureDate(raw: String?): LocalDate? {
    if (raw == null) return null
    val date = runCatching {
        if (raw.length == 10) LocalDate.parse(raw) else LocalDateTime.parse(raw).date
    }.getOrNull()
    return date?.takeIf { it.year in 1900..2200 }
}

internal data class AirlineIdentity(
    val slug: String,
    val name: String,
    val iata: String,
    val icao: String,
    val founded: Int?,
    val ceased: Int?,
    val brandSince: Int?,
    val markSha: String
) {
    fun existsIn(year: Int): Boolean = (founded == null || year >= founded) && (ceased == null || year <= ceased)
}

internal data class ResolvedFlightCarrier(
    val code: String,
    val name: String,
    val identity: AirlineIdentity?,
    val sharedIdentities: List<AirlineIdentity> = emptyList()
)

internal data class HistoricalCarrier(val iata: String, val icao: String, val name: String, val fromYear: Int, val through: LocalDate) {
    fun matches(code: String): Boolean = code == iata || code == icao
    fun existsOn(date: LocalDate): Boolean = date.year >= fromYear && date <= through
}

internal fun parseHistoricalCarriers(raw: String): List<HistoricalCarrier> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "iata\ticao\tname\tcountry\tfrom_year\tthrough\tsource")
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 7 && iataPattern.matches(f[0]) && icaoPattern.matches(f[1]) &&
            f[2].isNotBlank() && Regex("[A-Z]{2}").matches(f[3]) && f[6].startsWith("https://"))
        val from = f[4].toInt()
        val through = requireNotNull(airlineDepartureDate(f[5].takeIf { it.length == 10 }))
        require(from in 1900..through.year)
        HistoricalCarrier(f[0], f[1], f[2], from, through)
    }
    require(rows.map { it.icao }.distinct().size == rows.size)
    return rows
}

internal class FlightAirlineIdentities(
    val carriers: List<AirlineIdentity>,
    private val market: List<MarketCarrier> = emptyList(),
    private val historical: List<HistoricalCarrier> = emptyList()
) {
    // These are divisions of the same passenger airline, not separate ticketable designators.
    // Keep the source rows, but resolve their identical code pair to the carrier brand.
    private val cargoDivisions = setOf("air-india-cargo", "etihad-cargo", "kenya-airways-cargo",
        "qatar-airways-cargo", "southwest-cargo", "turkish-cargo", "virgin-atlantic-cargo", "lufthansa-cargo")
    private val byCode = carriers.flatMap { carrier ->
        listOf(carrier.iata to carrier, carrier.icao to carrier).filter { (code, _) ->
            code.isNotEmpty() && (carrier.slug !in cargoDivisions || carriers.none { passenger ->
                passenger.slug !in cargoDivisions &&
                    ((code == carrier.iata && code == passenger.iata) || (code == carrier.icao && code == passenger.icao))
            })
        }
    }
        .groupBy({ it.first }, { it.second })

    // The pinned upstream row reflects the combined Alaska/Hawaiian certificate, not historic codes.
    // Brand identity and operating designator are not interchangeable. The two cutovers are documented
    // in the owner/source evidence in catalogue-art/airlines/README.md.
    private val bySlug = carriers.associateBy { it.slug }
    private val hawaiianMarketingCutover = LocalDate(2026, 4, 22)
    private val hawaiianOperatingCutover = LocalDate(2025, 10, 29)
    private val wizzMaltaStart = LocalDate(2022, 9, 27)
    private val successorStarts = mapOf("km-malta-airlines" to LocalDate(2024, 3, 31),
        "ita-airways" to LocalDate(2021, 10, 15))

    private fun candidatesFor(code: String, date: LocalDate?): List<AirlineIdentity> {
        val hawaiian = bySlug["hawaiian-airlines"]
        if (hawaiian != null) {
            when (code) {
                "HA", "HAL" -> {
                    val cutover = if (code == "HA") hawaiianMarketingCutover else hawaiianOperatingCutover
                    return if (date == null || date < cutover) listOf(hawaiian) else emptyList()
                }
                "AS", "ASA" -> {
                    val cutover = if (code == "AS") hawaiianMarketingCutover else hawaiianOperatingCutover
                    if (date != null && date < cutover) return byCode[code].orEmpty().filter { it.slug != hawaiian.slug }
                }
            }
        }
        return byCode[code].orEmpty()
    }

    fun resolve(carrierCode: String?, flightNumber: String, departure: LocalDate?, legacy: Map<String, String> = emptyMap()): ResolvedFlightCarrier? {
        val code = airlineBrandCode(carrierCode, flightNumber) ?: return null
        if (code == "W4" || code == "WMT") {
            val brand = bySlug["wizz-air"]
            // Malta is a separate operator sharing the already-approved Wizz Air brand.
            if (brand != null) return ResolvedFlightCarrier(
                code, if (departure == null || departure >= wizzMaltaStart) "Wizz Air Malta" else code,
                brand.takeIf { departure != null && departure >= wizzMaltaStart }
            )
        }
        val alias = market.singleOrNull { (it.iata == code || it.icao == code) && it.target.isNotEmpty() }
        if (alias != null && (departure == null || alias.from == null || departure.year >= alias.from)) {
            val target = bySlug[alias.target]
            return ResolvedFlightCarrier(code, alias.name, target.takeIf { departure != null })
        }
        val datedHistory = historical.filter { it.matches(code) }
        val candidates = candidatesFor(code, departure).filter { candidate ->
            departure == null || (historical.none { it.icao == candidate.icao && !it.existsOn(departure) } &&
                successorStarts[candidate.slug]?.let { departure >= it } != false)
        }
        // New historical records are text-only until their artwork is individually approved.
        val historicalMatch = datedHistory.singleOrNull { departure == null || it.existsOn(departure) }
        if (candidates.isEmpty()) {
            val current = market.singleOrNull { (it.iata == code || it.icao == code) && (departure == null || it.from == null || departure.year >= it.from) }
            if (current != null) return ResolvedFlightCarrier(code, current.name, null)
            if (historicalMatch != null) return ResolvedFlightCarrier(code, historicalMatch.name, null)
            if (datedHistory.isNotEmpty()) return ResolvedFlightCarrier(code, code, null)
            val historicalHawaiian = (code == "HA" || code == "HAL") && bySlug.containsKey("hawaiian-airlines")
            return ResolvedFlightCarrier(code, if (historicalHawaiian) code else legacy[code] ?: code, null)
        }
        // SL is an official IATA controlled duplicate (Thai Lion Air / SAS Connect).
        // Date alone cannot disambiguate overlapping operation; explicit ICAO can.
        val eligible = if (departure == null) candidates else candidates.filter { it.existsIn(departure.year) }
        if (eligible.isEmpty() && departure != null) {
            val current = market.singleOrNull { (it.iata == code || it.icao == code) && it.from != null && departure.year >= it.from }
            if (current != null) return ResolvedFlightCarrier(code, current.name, null)
        }
        if (eligible.isEmpty() && historicalMatch != null) return ResolvedFlightCarrier(code, historicalMatch.name, null)
        val identity = eligible.singleOrNull()
        if (identity != null) return ResolvedFlightCarrier(code, identity.name, identity)
        // Different marks remain ambiguous. An identical mark may identify a brand group,
        // but never select an individual carrier or label it as such.
        val shared = eligible.takeIf { it.size > 1 && it.map { member -> member.markSha }.distinct().size == 1 }.orEmpty()
        val knownName = legacy[code]
        val label = shared.firstOrNull { it.name.equals(knownName, ignoreCase = true) }?.name ?: code
        return ResolvedFlightCarrier(code, label, null, shared)
    }
}

internal fun parseFlightAirlineIdentities(raw: String): FlightAirlineIdentities {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha")
    fun year(value: String): Int? = value.takeIf { it.isNotEmpty() }?.toInt()?.also { require(it in 1800..2200) }
    val seen = hashSetOf<String>()
    return FlightAirlineIdentities(lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 8 && slugPattern.matches(f[0]) && seen.add(f[0]) && f[1].isNotBlank())
        require((f[2].isEmpty() || (iataPattern.matches(f[2]) && validDesignator(f[2]))) && icaoPattern.matches(f[3]) && shaPattern.matches(f[7]))
        val founded = year(f[4])
        val ceased = year(f[5])
        require(founded == null || ceased == null || founded <= ceased)
        AirlineIdentity(f[0], f[1], f[2], f[3], founded, ceased, year(f[6]), f[7])
    })
}

internal data class AirlineRaster(val slug: String, val sha: String, val from: LocalDate, val through: LocalDate?) {
    val path: String get() = "files/catalogue/airline-marks/$sha.png"
    fun validOn(date: LocalDate) = date >= from && (through == null || date <= through)
}

internal fun parseAirlineRasters(raw: String): Map<String, AirlineRaster> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "slug\tmark_sha\tvalid_from\tvalid_through")
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 4 && slugPattern.matches(f[0]) && shaPattern.matches(f[1]))
        val from = requireNotNull(airlineDepartureDate(f[2].takeIf { it.length == 10 }))
        val through = f[3].takeIf { it.isNotEmpty() }?.let {
            requireNotNull(airlineDepartureDate(it.takeIf { it.length == 10 }))
        }
        require(through == null || through >= from)
        AirlineRaster(f[0], f[1], from, through)
    }
    require(rows.map { it.slug }.distinct().size == rows.size)
    return rows.associateBy { it.slug }
}

internal fun airlineRasterFor(rasters: Map<String, AirlineRaster>, carrier: ResolvedFlightCarrier, date: LocalDate?): AirlineRaster? {
    if (date == null) return null
    val candidates = carrier.identity?.let { listOf(it) } ?: carrier.sharedIdentities
    if (candidates.isEmpty()) return null
    val marks = candidates.map { identity ->
        if (!identity.existsIn(date.year) || (identity.brandSince != null && date.year < identity.brandSince)) return null
        rasters[identity.slug]?.takeIf { it.sha == identity.markSha && it.validOn(date) } ?: return null
    }
    // Every possible identity must have the same valid, approved source mark.
    return marks.firstOrNull()?.takeIf { first -> marks.all { it.sha == first.sha } }
}
