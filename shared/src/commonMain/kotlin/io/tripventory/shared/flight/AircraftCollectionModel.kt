package io.tripventory.shared.flight

import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AircraftRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier

/** Reviewed passenger commercial availability classification, separate from production status and rarity. */
enum class AircraftAvailability(val isActivelyFlownByPassengers: Boolean) {
    SCHEDULED_PASSENGER(true),
    LIMITED_PASSENGER(true),
    CHARTER(true),
    SPECIAL_EXPERIENCE(true),
    HISTORICAL(false),
    NON_PASSENGER(false),
    UNKNOWN(false);

    companion object {
        fun parse(raw: String?): AircraftAvailability =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

/** Collection scope keeping default progress attainable without hiding the full historical logbook. */
enum class AircraftCollectionScope(val isAttainableGoal: Boolean) {
    ESSENTIALS(true),
    COMMERCIAL(true),
    EXTENDED(true),
    LEGACY(false),
    NON_PASSENGER(false);

    companion object {
        fun parse(raw: String?): AircraftCollectionScope =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: EXTENDED
    }
}

/** Canonical catalogue entry normalized for hierarchy, rarity, availability, and album projections. */
data class AircraftCatalogEntry(
    val icao: String,
    val label: String,
    val manufacturer: String,
    val family: String,
    val model: String,
    val propulsion: String,
    val produced: Int,
    val productionStatus: String,
    val classic: Boolean,
    val availability: AircraftAvailability,
    val scope: AircraftCollectionScope,
    val seatCapacity: Int?,
    val seatBasis: String?,
) {
    val rarity: AircraftRarity? get() = AircraftRarity.of(produced, classic)
    val tier: RarityTier? get() = rarity?.tier
    val familyKey: String get() = "${manufacturer.ifBlank { "Unknown" }}:${family.ifBlank { icao }}"
    val isCommercialGoal: Boolean get() = scope in setOf(AircraftCollectionScope.COMMERCIAL, AircraftCollectionScope.ESSENTIALS) &&
        availability.isActivelyFlownByPassengers
    val isLegacy: Boolean get() = scope == AircraftCollectionScope.LEGACY || availability == AircraftAvailability.HISTORICAL
    val isNonPassenger: Boolean get() = scope == AircraftCollectionScope.NON_PASSENGER || availability == AircraftAvailability.NON_PASSENGER
}

fun AircraftTypeDto.toCatalogEntry(): AircraftCatalogEntry {
    val normalizedManufacturer = manufacturer.ifBlank { label.substringBefore(' ', missingDelimiterValue = "") }
    val normalizedModel = model.ifBlank {
        if (normalizedManufacturer.isNotBlank() && label.startsWith("$normalizedManufacturer ")) {
            label.removePrefix("$normalizedManufacturer ").trim()
        } else label.ifBlank { icao }
    }
    val normalizedFamily = family.ifBlank { normalizedModel.substringBefore('-') }
    return AircraftCatalogEntry(
        icao = icao.trim().uppercase(),
        label = label.ifBlank { "$normalizedManufacturer $normalizedModel".trim() },
        manufacturer = normalizedManufacturer,
        family = normalizedFamily,
        model = normalizedModel,
        propulsion = propulsion.trim().uppercase(),
        produced = produced,
        productionStatus = productionStatus.trim().uppercase(),
        classic = classic,
        availability = AircraftAvailability.parse(availability),
        scope = AircraftCollectionScope.parse(collectionScope),
        seatCapacity = seatCapacity,
        seatBasis = seatBasis,
    )
}

/** One completed or diverted flight reduced to evidence needed for fleet, family, and passport projections. */
data class RichFlownFlight(
    val flightId: String,
    val typeCode: String?,
    val registration: String?,
    val originIata: String?,
    val destinationIata: String?,
    val airlineCode: String?,
    val airlineName: String?,
    /** ISO day (`YYYY-MM-DD`) when known; null for month/year/undated flights so dates are never invented. */
    val flownDate: String?,
    /** Optional precomputed great-circle distance; derived from [airportsByIata] when absent. */
    val distanceKm: Double? = null,
    val carrierEra: CarrierEra? = null,
    val elapsedMinutes: Long? = null,
    val departureUtc: String? = null,
)

/** Collected personal record for one ICAO aircraft type (or an unknown code retained honestly as flight history). */
data class CollectedAircraftRecord(
    val typeCode: String,
    val entry: AircraftCatalogEntry?,
    val flights: Int,
    val firstFlownDate: String?,
    val latestFlownDate: String?,
    val totalDistanceKm: Double?,
    val measuredFlightCount: Int,
    /** Registration -> encounter count, most repeated first. */
    val tails: List<Pair<String, Int>>,
    /** Airline code -> flight count, most flown first. */
    val airlines: List<Pair<String, Int>>,
    /** Airport IATA -> touch count (origin/destination), most visited first. */
    val airports: List<Pair<String, Int>>,
    /** Unordered route key ("AAA-BBB") -> flight count, most flown first. */
    val routes: List<Pair<String, Int>>,
    val flightIds: List<String>,
) {
    val isCollected: Boolean get() = flights > 0
    val isKnownType: Boolean get() = entry != null
    val label: String get() = entry?.label ?: typeCode
    val rarity: AircraftRarity? get() = entry?.rarity
    val tier: RarityTier? get() = entry?.tier
    val repeatTails: List<Pair<String, Int>> get() = tails.filter { it.second > 1 }
    val uniqueTailCount: Int get() = tails.size
}

/** Aggregated family progress linking Manufacturer -> Family -> Variant types. */
data class AircraftFamilyProgress(
    val familyKey: String,
    val manufacturer: String,
    val family: String,
    val variants: List<AircraftCatalogEntry>,
    val collectedIcaos: Set<String>,
    val totalFlights: Int,
) {
    val collectedCount: Int get() = variants.count { it.isCommercialGoal && it.icao in collectedIcaos }
    val totalCount: Int get() = variants.count { it.isCommercialGoal }
    val isStarted: Boolean get() = collectedCount > 0
    val isComplete: Boolean get() = totalCount > 0 && collectedCount == totalCount
}

/** Airline personal collection summary derived from completed/diverted flights. */
data class CollectedAirlineRecord(
    val code: String,
    val name: String,
    val flights: Int,
    val firstFlownDate: String?,
    val latestFlownDate: String?,
    val aircraftTypes: List<String>,
    val airports: List<String>,
    val isHistorical: Boolean = false,
    val eraKey: String = code,
    val country: String? = null,
)

/** Portfolio-level aviation accomplishment summary (avoids demotivating global denominators). */
data class AviationCollectionSummary(
    val totalFlights: Int,
    val distinctAircraftTypes: Int,
    val distinctKnownTypes: Int,
    val distinctFamilies: Int,
    val distinctManufacturers: Int,
    val distinctRegistrations: Int,
    val distinctAirports: Int,
    val distinctAirlines: Int,
    val completedAlbums: Int,
    val almostCompleteAlbums: Int,
)

/** Builds the canonical 4-level aviation collection projections from completed flights and catalogue entries. */
object AircraftCollectionBuilder {
    fun buildRecords(
        flown: List<RichFlownFlight>,
        catalogue: Map<String, AircraftCatalogEntry>,
        airportsByIata: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    ): List<CollectedAircraftRecord> {
        val grouped = flown.mapNotNull { flight ->
            val code = flight.typeCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            code to flight
        }.groupBy({ it.first }, { it.second })

        return grouped.map { (code, flights) ->
            val entry = catalogue[code]
            val dates = flights.mapNotNull { it.flownDate?.take(10)?.takeIf { d -> d.length == 10 } }.sorted()
            val tails = flights.mapNotNull { it.registration?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }
                .groupingBy { it }.eachCount().toList()
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            val airlines = flights.mapNotNull { it.airlineCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }
                .groupingBy { it }.eachCount().toList()
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            val airports = flights.flatMap { f ->
                listOfNotNull(
                    f.originIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty),
                    f.destinationIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty),
                )
            }.groupingBy { it }.eachCount().toList()
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            val routes = flights.mapNotNull { f ->
                val o = f.originIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val d = f.destinationIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                if (o == d) null else listOf(o, d).sorted().joinToString("–")
            }.groupingBy { it }.eachCount().toList()
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

            var distanceSum = 0.0
            var measured = 0
            for (f in flights) {
                val dist = f.distanceKm ?: run {
                    val o = f.originIata?.trim()?.uppercase()?.let { airportsByIata[it] }
                    val d = f.destinationIata?.trim()?.uppercase()?.let { airportsByIata[it] }
                    val oLat = o?.latitude
                    val oLon = o?.longitude
                    val dLat = d?.latitude
                    val dLon = d?.longitude
                    if (oLat != null && oLon != null && dLat != null && dLon != null) {
                        FlightDistanceCalculator.greatCircleKm(GeoCoordinate(oLat, oLon), GeoCoordinate(dLat, dLon))
                    } else null
                }
                if (dist != null && dist.isFinite() && dist >= 0.0) {
                    distanceSum += dist
                    measured++
                }
            }

            CollectedAircraftRecord(
                typeCode = code,
                entry = entry,
                flights = flights.size,
                firstFlownDate = dates.firstOrNull(),
                latestFlownDate = dates.lastOrNull(),
                totalDistanceKm = if (measured > 0) distanceSum else null,
                measuredFlightCount = measured,
                tails = tails,
                airlines = airlines,
                airports = airports,
                routes = routes,
                flightIds = flights.map { it.flightId },
            )
        }.sortedWith(
            compareBy<CollectedAircraftRecord> { it.rarity?.ordinal ?: Int.MAX_VALUE }
                .thenByDescending { it.flights }
                .thenBy { it.typeCode }
        )
    }

    fun buildFamilies(
        catalogue: List<AircraftCatalogEntry>,
        recordsByIcao: Map<String, CollectedAircraftRecord>,
    ): List<AircraftFamilyProgress> =
        catalogue.groupBy { it.familyKey }.values.map { variants ->
            val first = variants.first()
            val sorted = variants.sortedWith(compareBy<AircraftCatalogEntry> { it.model }.thenBy { it.icao })
            val collected = sorted.mapNotNullTo(linkedSetOf()) { v -> v.icao.takeIf { (recordsByIcao[v.icao]?.flights ?: 0) > 0 } }
            val flights = sorted.sumOf { recordsByIcao[it.icao]?.flights ?: 0 }
            AircraftFamilyProgress(
                familyKey = first.familyKey,
                manufacturer = first.manufacturer,
                family = first.family,
                variants = sorted,
                collectedIcaos = collected,
                totalFlights = flights,
            )
        }.sortedWith(
            compareByDescending<AircraftFamilyProgress> { it.collectedCount > 0 }
                .thenBy { it.manufacturer }
                .thenBy { it.family }
        )

    fun buildAirlines(flown: List<RichFlownFlight>): List<CollectedAirlineRecord> =
        flown.mapNotNull { flight ->
            val code = flight.airlineCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            (flight.carrierEra?.key ?: code) to flight
        }.groupBy({ it.first }, { it.second }).map { (eraKey, flights) ->
            val era = flights.first().carrierEra
            val code = era?.iata ?: flights.first().airlineCode.orEmpty().trim().uppercase()
            val dates = flights.mapNotNull { it.flownDate?.take(10)?.takeIf { d -> d.length == 10 } }.sorted()
            val name = flights.firstNotNullOfOrNull { it.airlineName?.takeIf(String::isNotBlank) } ?: code
            val types = flights.mapNotNullTo(linkedSetOf()) { it.typeCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }.sorted()
            val airports = flights.flatMap { f ->
                listOfNotNull(
                    f.originIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty),
                    f.destinationIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty),
                )
            }.distinct().sorted()
            CollectedAirlineRecord(
                code = code,
                name = name,
                flights = flights.size,
                firstFlownDate = dates.firstOrNull(),
                latestFlownDate = dates.lastOrNull(),
                aircraftTypes = types,
                airports = airports,
                eraKey = eraKey,
                country = era?.country,
                isHistorical = era?.end != null,
            )
        }.sortedWith(compareByDescending<CollectedAirlineRecord> { it.flights }.thenBy { it.name })

    fun buildSummary(
        flown: List<RichFlownFlight>,
        records: List<CollectedAircraftRecord>,
        airlines: List<CollectedAirlineRecord>,
        albums: List<AviationAlbumProgress>,
    ): AviationCollectionSummary {
        val knownRecords = records.filter { it.isKnownType }
        val distinctFamilies = knownRecords.mapNotNullTo(linkedSetOf()) { it.entry?.familyKey }.size
        val distinctManufacturers = knownRecords.mapNotNullTo(linkedSetOf()) { it.entry?.manufacturer?.takeIf(String::isNotBlank) }.size
        val distinctRegistrations = records.flatMapTo(linkedSetOf()) { r -> r.tails.map { it.first } }.size
        val distinctAirports = flown.flatMapTo(linkedSetOf()) { f ->
            listOfNotNull(
                f.originIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty),
                f.destinationIata?.trim()?.uppercase()?.takeIf(String::isNotEmpty),
            )
        }.size
        return AviationCollectionSummary(
            totalFlights = flown.size,
            distinctAircraftTypes = records.size,
            distinctKnownTypes = knownRecords.size,
            distinctFamilies = distinctFamilies,
            distinctManufacturers = distinctManufacturers,
            distinctRegistrations = distinctRegistrations,
            distinctAirports = distinctAirports,
            distinctAirlines = airlines.size,
            completedAlbums = albums.count { it.isComplete },
            almostCompleteAlbums = AviationAlmostComplete.rank(albums, limit = 100).size,
        )
    }

    /** Formats a calm, human explanation of why an aircraft holds its rarity tier (no fabricated stats). */
    fun rarityExplanationKey(entry: AircraftCatalogEntry): String = when {
        entry.classic && entry.produced < AircraftRarity.CLASSIC_MYTHIC_BELOW -> "aviation.rarity.why.classic_mythic"
        entry.produced < AircraftRarity.LEGENDARY.minProduced -> "aviation.rarity.why.mythic"
        entry.produced < AircraftRarity.EPIC.minProduced -> "aviation.rarity.why.legendary"
        entry.produced < AircraftRarity.RARE.minProduced -> "aviation.rarity.why.epic"
        entry.produced < AircraftRarity.UNCOMMON.minProduced -> "aviation.rarity.why.rare"
        entry.produced < AircraftRarity.COMMON.minProduced -> "aviation.rarity.why.uncommon"
        else -> "aviation.rarity.why.common"
    }
}
