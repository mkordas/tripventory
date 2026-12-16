package io.tripventory.compose

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

internal const val AIRLINE_IDENTITY_PACK = "files/catalogue/airline-reference.tsv"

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
    val markSha: String,
    val approval: AirlineRaster? = null,
    val legacyCodes: String = "",
    val marketMember: Boolean = false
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
        "ita-airways" to LocalDate(2021, 10, 15),
        "british-airways" to LocalDate(1974, 3, 31),
        "swiss-international-air-lines" to LocalDate(2002, 3, 31),
        "norwegian-air-sweden" to LocalDate(2021, 11, 1))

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
        val datedHistory = historical.filter { it.matches(code) }
        val eligibleHistory = datedHistory.filter { departure == null || it.existsOn(departure) }
        val possible = candidatesFor(code, departure)
        val eligible = possible.filter { candidate ->
            departure == null || (
                candidate.existsIn(departure.year) &&
                    historical.none { it.icao == candidate.icao && it.iata == candidate.iata && !it.existsOn(departure) } &&
                    successorStarts[candidate.slug]?.let { departure >= it } != false
                )
        }
        val marketMatches = market.filter { it.iata == code || it.icao == code }
        val eligibleMarket = marketMatches.filter { member ->
            (departure == null || member.from == null || departure.year >= member.from) &&
                // A market name is not independent evidence that a known carrier was active on this date.
                (carriers.none { it.icao == member.icao && it.iata == member.iata } ||
                    eligible.any { it.icao == member.icao && it.iata == member.iata }) &&
                (departure == null || historical.none {
                    it.icao == member.icao && it.iata == member.iata && !it.existsOn(departure)
                })
        }
        val identityPairs = eligible.map { it.icao to it.iata }.toSet()
        val otherPairs = (eligibleHistory.map { it.icao to it.iata } +
            eligibleMarket.map { it.icao to it.iata }).toSet()
        // A text-only historical/market operator can compete with an artwork identity.
        // Never allow the artwork pack or current market name to hide that ambiguity.
        if ((identityPairs + otherPairs).size > 1 && (otherPairs - identityPairs).isNotEmpty()) {
            return ResolvedFlightCarrier(code, code, null)
        }
        val identity = eligible.singleOrNull()
        if (identity != null) return ResolvedFlightCarrier(code, identity.name, identity)
        if (eligible.isEmpty()) {
            val historic = eligibleHistory.singleOrNull()
            if (historic != null) return ResolvedFlightCarrier(code, historic.name, null)
            val member = eligibleMarket.singleOrNull()
            if (member != null) {
                val target = bySlug[member.target]
                return ResolvedFlightCarrier(code, member.name, target.takeIf { departure != null })
            }
            val historicalHawaiian = (code == "HA" || code == "HAL") && bySlug.containsKey("hawaiian-airlines")
            val known = possible.isNotEmpty() || byCode[code].orEmpty().isNotEmpty() ||
                datedHistory.isNotEmpty() || marketMatches.isNotEmpty() || historicalHawaiian
            return ResolvedFlightCarrier(code, if (known) code else legacy[code] ?: code, null)
        }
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
    require(lines.firstOrNull() == "slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha\tvalid_from\tvalid_through\tlegacy_codes\tmarket_member")
    fun year(value: String): Int? = value.takeIf { it.isNotEmpty() }?.toInt()?.also { require(it in 1800..2200) }
    val seen = hashSetOf<String>()
    return FlightAirlineIdentities(lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 12 && slugPattern.matches(f[0]) && seen.add(f[0]) && f[1].isNotBlank())
        require((f[2].isEmpty() || (iataPattern.matches(f[2]) && validDesignator(f[2]))) && icaoPattern.matches(f[3]) && shaPattern.matches(f[7]))
        val founded = year(f[4])
        val ceased = year(f[5])
        require(founded == null || ceased == null || founded <= ceased)
        val start = f[8].takeIf(String::isNotEmpty)?.let {
            requireNotNull(airlineDepartureDate(it.takeIf { value -> value.length == 10 }))
        }
        val end = f[9].takeIf(String::isNotEmpty)?.let {
            requireNotNull(airlineDepartureDate(it.takeIf { value -> value.length == 10 }))
        }
        require(end == null || (start != null && end >= start))
        val approval = start?.let { AirlineRaster(f[0], f[7], it, end) }
        require(f[10] in setOf("", "I", "C", "IC") && ('I' !in f[10] || f[2].isNotEmpty()))
        require(f[11] in setOf("", "1"))
        AirlineIdentity(f[0], f[1], f[2], f[3], founded, ceased, year(f[6]), f[7], approval, f[10], f[11] == "1")
    })
}

internal data class AirlineRaster(val slug: String, val sha: String, val from: LocalDate, val through: LocalDate?) {
    val path: String get() = "files/catalogue/airline-marks/$sha.png"
    fun validOn(date: LocalDate) = date >= from && (through == null || date <= through)
}

internal fun airlineRasterFor(
    carrier: ResolvedFlightCarrier, date: LocalDate?,
    approval: (AirlineIdentity) -> AirlineRaster? = { it.approval }
): AirlineRaster? {
    if (date == null) return null
    val candidates = carrier.identity?.let { listOf(it) } ?: carrier.sharedIdentities
    if (candidates.isEmpty()) return null
    val marks = candidates.map { identity ->
        if (!identity.existsIn(date.year) || (identity.brandSince != null && date.year < identity.brandSince)) return null
        approval(identity)?.takeIf { it.sha == identity.markSha && it.validOn(date) } ?: return null
    }
    // Every possible identity must have the same valid, approved source mark.
    return marks.firstOrNull()?.takeIf { first -> marks.all { it.sha == first.sha } }
}
