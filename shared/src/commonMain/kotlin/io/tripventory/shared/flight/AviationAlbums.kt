package io.tripventory.shared.flight

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.offline.airports.AirportWorldSets
import io.tripventory.shared.offline.airports.AviationTrait

enum class AviationAlbumCategory { AIRCRAFT, AIRPORT }

enum class AviationAlbumKind { CURATED_EDITION, DYNAMIC_SET }

enum class AviationAlbumId(
    val category: AviationAlbumCategory,
    val kind: AviationAlbumKind,
    val titleKey: String,
    val subtitleKey: String,
    val isLegacy: Boolean = false,
) {
    // Aircraft albums
    AVIATION_ESSENTIALS(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.essentials.title", "aviation.album.essentials.subtitle",
    ),
    DREAMLINER_FAMILY(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.dreamliner.title", "aviation.album.dreamliner.subtitle",
    ),
    A350_FAMILY(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.a350.title", "aviation.album.a350.subtitle",
    ),
    AIRBUS_FAMILIES(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.airbus.title", "aviation.album.airbus.subtitle",
    ),
    BOEING_FAMILIES(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.boeing.title", "aviation.album.boeing.subtitle",
    ),
    MODERN_WIDEBODIES(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.widebodies.title", "aviation.album.widebodies.subtitle",
    ),
    REGIONAL_JETS(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.regional_jets.title", "aviation.album.regional_jets.subtitle",
    ),
    TURBOPROPS(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.turboprops.title", "aviation.album.turboprops.subtitle",
    ),
    JUMBO_JETS(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.jumbos.title", "aviation.album.jumbos.subtitle",
    ),
    AVIATION_LEGENDS(
        AviationAlbumCategory.AIRCRAFT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.legends.title", "aviation.album.legends.subtitle",
        isLegacy = true,
    ),

    // Airport albums (unified with AirportWorldSets and airport-collector-editions.tsv)
    MEGA_HUBS_30(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.DYNAMIC_SET,
        "aviation.album.mega_hubs.title", "aviation.album.mega_hubs.subtitle",
    ),
    EXTREME_APPROACHES_STOL(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.DYNAMIC_SET,
        "aviation.album.extreme.title", "aviation.album.extreme.subtitle",
    ),
    HIGH_ALTITUDE_AIRPORTS(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.DYNAMIC_SET,
        "aviation.album.high_altitude.title", "aviation.album.high_altitude.subtitle",
    ),
    POLAR_RUNWAYS(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.DYNAMIC_SET,
        "aviation.album.polar.title", "aviation.album.polar.subtitle",
    ),
    VAULTED_LEGENDS(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.DYNAMIC_SET,
        "aviation.album.vaulted.title", "aviation.album.vaulted.subtitle",
        isLegacy = true,
    ),
    AIRPORT_COMPLETION_PL(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.pl_airports.title", "aviation.album.pl_airports.subtitle",
    ),
    AIRPORT_COMPLETION_NL(
        AviationAlbumCategory.AIRPORT, AviationAlbumKind.CURATED_EDITION,
        "aviation.album.nl_airports.title", "aviation.album.nl_airports.subtitle",
    ),
}

data class AviationAlbumMember(
    /** Canonical ICAO (aircraft) or IATA/entity key (airport). */
    val key: String,
    val label: String,
    val collected: Boolean,
    /** Canonical GeoEntity ID for airports; null for aircraft or when absent from local snapshot. */
    val entityId: String? = null,
    val isFamily: Boolean = false,
    val familyKey: String? = null,
    val variantCodes: Set<String> = emptySet(),
    val isLegacy: Boolean = false,
)

data class AviationAlbumProgress(
    val id: AviationAlbumId,
    val members: List<AviationAlbumMember>,
    /** Expected fixed denominator for curated editions so partial local catalogues never shrink the album. */
    val expectedTotal: Int = members.size,
) {
    val done: Int get() = members.count { it.collected }
    val total: Int get() = maxOf(expectedTotal, members.size)
    val remaining: Int get() = (total - done).coerceAtLeast(0)
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val isComplete: Boolean get() = total > 0 && done >= total
    val nextMissing: List<AviationAlbumMember> get() = members.filter { !it.collected && !it.isLegacy }
}

data class AviationAlmostCompleteItem(
    val album: AviationAlbumProgress,
    val score: Double,
)

/** Unified album builder reusing canonical aircraft catalogue, AirportWorldSets, and fixed country editions. */
object AviationAlbums {
    private val countryEditions = editionRows.lines().map { it.split('\t') }
        .filter { it[1] == "COUNTRY" }.associate { it.first() to it[2].split(',') }

    private fun roster(id: AviationAlbumId) = countryEditions.getValue(id.name)
    private fun pair(a: AirportSnapshotEntryDto) = "${a.icaoCode}:${a.iataCode}".uppercase()

    private val ESSENTIALS_FAMILIES = listOf(
        "Airbus:A220", "Airbus:A320", "Airbus:A330", "Airbus:A350", "Airbus:A380",
        "Boeing:737", "Boeing:757", "Boeing:767", "Boeing:777", "Boeing:787",
        "Embraer:E-Jet", "Embraer:E-Jet E2",
        "Bombardier:CRJ",
        "de Havilland Canada:Dash 8",
        "ATR:ATR 72",
    )
    private val DREAMLINER_ICAOS = listOf("B788", "B789", "B78X")
    private val A350_ICAOS = listOf("A359", "A35K")
    private val AIRBUS_FAMILY_LIST = listOf("Airbus:A220", "Airbus:A320", "Airbus:A330", "Airbus:A340", "Airbus:A350", "Airbus:A380")
    private val BOEING_FAMILY_LIST = listOf("Boeing:717", "Boeing:737", "Boeing:747", "Boeing:757", "Boeing:767", "Boeing:777", "Boeing:787")
    private val WIDEBODY_FAMILIES = listOf(
        "Airbus:A330", "Airbus:A350", "Airbus:A380",
        "Boeing:747", "Boeing:767", "Boeing:777", "Boeing:787",
    )
    private val REGIONAL_JET_FAMILIES = listOf("Airbus:A220", "Embraer:E-Jet", "Embraer:E-Jet E2", "Embraer:ERJ", "Bombardier:CRJ")
    private val TURBOPROP_FAMILIES = listOf(
        "ATR:ATR 42", "ATR:ATR 72",
        "de Havilland Canada:Dash 8", "de Havilland Canada:DHC-6",
        "Saab:Saab 340", "Pilatus:PC-12", "Cessna:Caravan",
    )
    private val JUMBO_ICAOS = listOf("B744", "B748", "A388")
    private val LEGEND_ICAOS = listOf("CONC", "B741", "B742", "B74S", "B703", "B722", "DC10", "L101", "MD11", "DC3", "A343", "T154")

    fun buildAircraftAlbums(
        catalogue: List<AircraftCatalogEntry>,
        collectedIcaos: Set<String>,
    ): List<AviationAlbumProgress> {
        val byIcao = catalogue.associateBy { it.icao }
        val collectedFamilies = collectedIcaos.mapNotNullTo(linkedSetOf()) { byIcao[it]?.familyKey }

        fun familyMembers(familyKeys: List<String>) = familyKeys.map { key ->
            val familyName = key.substringAfter(':')
            val variants = catalogue.filter { it.familyKey == key && !it.isNonPassenger }
            val repIcao = variants.firstOrNull { it.icao in collectedIcaos }?.icao
                ?: variants.firstOrNull { it.isCommercialGoal }?.icao ?: variants.firstOrNull()?.icao
                ?: familyName
            AviationAlbumMember(
                key = repIcao,
                label = familyName,
                collected = key in collectedFamilies,
                isFamily = true,
                familyKey = key,
                variantCodes = variants.mapTo(linkedSetOf()) { it.icao },
                isLegacy = variants.isNotEmpty() && variants.all { it.isLegacy },
            )
        }

        fun icaoMembers(icaos: List<String>, legacyDefault: Boolean = false) = icaos.mapNotNull { code ->
            val entry = byIcao[code] ?: return@mapNotNull null
            AviationAlbumMember(
                key = code,
                label = entry.model,
                collected = code in collectedIcaos,
                isLegacy = legacyDefault || entry.isLegacy,
            )
        }

        return listOf(
            AviationAlbumProgress(AviationAlbumId.AVIATION_ESSENTIALS, familyMembers(ESSENTIALS_FAMILIES), ESSENTIALS_FAMILIES.size),
            AviationAlbumProgress(AviationAlbumId.DREAMLINER_FAMILY, icaoMembers(DREAMLINER_ICAOS), DREAMLINER_ICAOS.size),
            AviationAlbumProgress(AviationAlbumId.A350_FAMILY, icaoMembers(A350_ICAOS), A350_ICAOS.size),
            AviationAlbumProgress(AviationAlbumId.AIRBUS_FAMILIES, familyMembers(AIRBUS_FAMILY_LIST), AIRBUS_FAMILY_LIST.size),
            AviationAlbumProgress(AviationAlbumId.BOEING_FAMILIES, familyMembers(BOEING_FAMILY_LIST), BOEING_FAMILY_LIST.size),
            AviationAlbumProgress(AviationAlbumId.MODERN_WIDEBODIES, familyMembers(WIDEBODY_FAMILIES), WIDEBODY_FAMILIES.size),
            AviationAlbumProgress(AviationAlbumId.REGIONAL_JETS, familyMembers(REGIONAL_JET_FAMILIES), REGIONAL_JET_FAMILIES.size),
            AviationAlbumProgress(AviationAlbumId.TURBOPROPS, familyMembers(TURBOPROP_FAMILIES), TURBOPROP_FAMILIES.size),
            AviationAlbumProgress(AviationAlbumId.JUMBO_JETS, icaoMembers(JUMBO_ICAOS), JUMBO_ICAOS.size),
            AviationAlbumProgress(AviationAlbumId.AVIATION_LEGENDS, icaoMembers(LEGEND_ICAOS, legacyDefault = true), LEGEND_ICAOS.size),
        ).filter { it.total > 0 }
    }

    fun buildAirportAlbums(
        airports: List<AirportSnapshotEntryDto>,
        visitedIds: Set<String>,
    ): List<AviationAlbumProgress> {
        val activeByPair = airports
            .filter { !it.isVaulted && it.lifecycleStatus == "ACTIVE" && it.iataCode.isNotBlank() }
            .groupBy(::pair)
            .mapValues { (_, list) -> list.distinctBy { it.geoEntityId }.singleOrNull() }

        fun worldSetAlbum(id: AviationAlbumId, set: AirportWorldSet): AviationAlbumProgress {
            val members = AirportWorldSets.members(set, airports).map { a ->
                AviationAlbumMember(
                    key = a.iataCode,
                    label = a.cityName?.takeIf(String::isNotBlank) ?: a.name,
                    collected = a.geoEntityId in visitedIds,
                    entityId = a.geoEntityId,
                    isLegacy = set == AirportWorldSet.VAULTED_LEGENDS,
                )
            }
            return AviationAlbumProgress(id, members, members.size)
        }

        fun highAltitudeAlbum(): AviationAlbumProgress {
            val members = airports
                .filter { !it.isVaulted && it.lifecycleStatus == "ACTIVE" && AviationTrait.HIGH_ELEVATION.name in it.aviationTraits }
                .sortedWith(compareByDescending<AirportSnapshotEntryDto> { it.elevationMeters ?: 0 }.thenBy { it.iataCode })
                .map { a ->
                    AviationAlbumMember(
                        key = a.iataCode,
                        label = a.cityName?.takeIf(String::isNotBlank) ?: a.name,
                        collected = a.geoEntityId in visitedIds,
                        entityId = a.geoEntityId,
                    )
                }
            return AviationAlbumProgress(AviationAlbumId.HIGH_ALTITUDE_AIRPORTS, members, members.size)
        }

        fun fixedEditionAlbum(id: AviationAlbumId, codes: List<String>): AviationAlbumProgress {
            val members = codes.map { code ->
                val iata = code.substringAfter(':')
                val a = activeByPair[code]
                AviationAlbumMember(
                    key = iata,
                    label = a?.cityName?.takeIf(String::isNotBlank) ?: a?.name ?: iata,
                    collected = a != null && a.geoEntityId in visitedIds,
                    entityId = a?.geoEntityId,
                )
            }
            return AviationAlbumProgress(id, members, codes.size)
        }

        return listOf(
            worldSetAlbum(AviationAlbumId.MEGA_HUBS_30, AirportWorldSet.MEGA_HUBS),
            worldSetAlbum(AviationAlbumId.EXTREME_APPROACHES_STOL, AirportWorldSet.EXTREME_APPROACHES_STOL),
            highAltitudeAlbum(),
            worldSetAlbum(AviationAlbumId.POLAR_RUNWAYS, AirportWorldSet.POLAR_RUNWAYS),
            fixedEditionAlbum(AviationAlbumId.AIRPORT_COMPLETION_PL, roster(AviationAlbumId.AIRPORT_COMPLETION_PL)),
            fixedEditionAlbum(AviationAlbumId.AIRPORT_COMPLETION_NL, roster(AviationAlbumId.AIRPORT_COMPLETION_NL)),
            worldSetAlbum(AviationAlbumId.VAULTED_LEGENDS, AirportWorldSet.VAULTED_LEGENDS),
        ).filter { it.total > 0 }
    }

    /** Returns the album IDs containing a given canonical aircraft ICAO or airport entity ID. */
    fun albumsForAircraft(icao: String, albums: List<AviationAlbumProgress>): List<AviationAlbumProgress> {
        val code = icao.trim().uppercase()
        return albums.filter { album ->
            album.id.category == AviationAlbumCategory.AIRCRAFT && album.members.any { if (it.isFamily) code in it.variantCodes else it.key.equals(code, ignoreCase = true) }
        }
    }

    fun albumsForAirport(geoEntityId: String, albums: List<AviationAlbumProgress>): List<AviationAlbumProgress> =
        albums.filter { album ->
            album.id.category == AviationAlbumCategory.AIRPORT && album.members.any { it.entityId == geoEntityId }
        }

    /** Exact non-ranking album memberships derivable from a single [AirportSnapshotEntryDto] without loading all airports. */
    fun albumIdsForAirportEntry(airport: AirportSnapshotEntryDto): List<AviationAlbumId> = buildList {
        if (airport.isVaulted) {
            add(AviationAlbumId.VAULTED_LEGENDS)
            return@buildList
        }
        if (airport.lifecycleStatus != "ACTIVE") return@buildList
        val iata = pair(airport)
        val extreme = setOf(AviationTrait.SPECIAL_APPROACH.name, AviationTrait.SHORT_RUNWAY.name)
        if (airport.aviationTraits.any { it in extreme }) add(AviationAlbumId.EXTREME_APPROACHES_STOL)
        if (AviationTrait.HIGH_ELEVATION.name in airport.aviationTraits) add(AviationAlbumId.HIGH_ALTITUDE_AIRPORTS)
        if ((airport.latitude?.let { kotlin.math.abs(it) } ?: 0.0) >= AirportWorldSets.POLAR_LATITUDE) add(AviationAlbumId.POLAR_RUNWAYS)
        if (iata in roster(AviationAlbumId.AIRPORT_COMPLETION_PL)) add(AviationAlbumId.AIRPORT_COMPLETION_PL)
        if (iata in roster(AviationAlbumId.AIRPORT_COMPLETION_NL)) add(AviationAlbumId.AIRPORT_COMPLETION_NL)
    }
}

/** Recommends realistic, attainable collections close to completion while excluding legacy-only sets. */
object AviationAlmostComplete {
    fun rank(albums: List<AviationAlbumProgress>, limit: Int = 4): List<AviationAlmostCompleteItem> =
        albums
            .filter { album ->
                !album.id.isLegacy &&
                    !album.isComplete &&
                    album.done > 0 &&
                    album.remaining in 1..4 && album.nextMissing.size == album.remaining &&
                    album.nextMissing.all { !it.isFamily || it.variantCodes.isNotEmpty() } &&
                    (album.id.category != AviationAlbumCategory.AIRPORT || album.nextMissing.all { it.entityId != null }) &&
                    album.total >= 2
            }
            .map { album ->
                val proximity = when (album.remaining) {
                    1 -> 1.0
                    2 -> 0.72
                    3 -> 0.48
                    else -> 0.30
                }
                val editionBoost = if (album.id.kind == AviationAlbumKind.CURATED_EDITION) 0.08 else 0.0
                AviationAlmostCompleteItem(album, album.fraction * 0.65 + proximity * 0.35 + editionBoost)
            }
            .sortedByDescending { it.score }
            .take(limit)
}
