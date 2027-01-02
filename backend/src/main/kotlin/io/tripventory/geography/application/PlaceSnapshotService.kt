package io.tripventory.geography.application

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.experience.toCompactSummary
import io.tripventory.experience.application.ExperienceCatalogueSource
import io.tripventory.experience.application.ExperienceContentException
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.autovisit.VisitPlaceFacts
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.countries.application.TouristArrivals
import io.tripventory.sets.application.WorldSetCatalog
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.CityRarity
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.places.PlaceSearchIndex
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Territorial parent facts attached to a place for read-time rarity and offline propagation. */
data class SnapshotCountryParent(
    val geoEntityId: UUID,
    val name: String,
    val iso3: String?,
    val iso2: String?,
    val mapKey: String?
)

/** Raw World Set attraction row loaded from PostgreSQL. */
data class AttractionSnapshotRow(
    val geoEntityId: UUID,
    val name: String,
    val lifecycleStatus: String,
    val latitude: Double?,
    val longitude: Double?,
    val categoryCode: String?,
    val annualVisitors: Long?,
    val visitorsSource: String?,
    val nearestHubKm: Double?,
    val elevationMeters: Int?,
    val isRoadlessIsland: Boolean,
    val unescoRef: String?,
    val withinCityBoundaryParentId: UUID?,
    val worldSetCodes: List<String>,
    val parentCountries: List<SnapshotCountryParent>,
    val explore: ExploreMetadata = ExploreMetadata(Int.MAX_VALUE)
)

/** Raw city row loaded from PostgreSQL. */
data class CitySnapshotRow(
    val geoEntityId: UUID,
    val canonicalName: String,
    val displayName: String,
    val lifecycleStatus: String,
    val latitude: Double?,
    val longitude: Double?,
    val population: Long?,
    val geoNamesIds: Set<Long>,
    val parentCountries: List<SnapshotCountryParent>,
    /** Names by UI language that differ from [displayName]. */
    val localizedNames: Map<String, String> = emptyMap()
)

/** One canonical entry served by `GET /api/v1/places/snapshot`. */
data class PlaceSnapshotRecord(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val countryName: String?,
    val countryIso3: String?,
    val lifecycleStatus: String,
    val latitude: Double?,
    val longitude: Double?,
    val categoryCode: String?,
    val rarityTier: RarityTier?,
    val withinCityBoundaryParentId: UUID?,
    val parentCountryIds: List<UUID>,
    val worldSetCodes: List<String>,
    val searchRank: Long?,
    val explore: ExploreMetadata? = null,
    val localizedNames: Map<String, String> = emptyMap()
)

/** Versioned snapshot of World Set attractions, national capitals, World Top Cities 250, and top core cities. */
data class PlaceSnapshot(val version: String, val places: List<PlaceSnapshotRecord>, val exploreEdition: ExploreEdition? = null)

interface PlaceSnapshotRepository {
    fun loadWorldSetAttractions(): List<AttractionSnapshotRow>
    fun loadCuratedAndTopCities(
        curatedIso3: Set<String>,
        curatedLowerNames: Set<String>,
        curatedGeoNamesIds: Set<Long>,
        maxCities: Int
    ): List<CitySnapshotRow>
}

@Service
class PlaceSnapshotService(
    private val repository: PlaceSnapshotRepository,
    private val worldSets: WorldSetCatalogLoader,
    /** How long a built snapshot is reused; 0 disables caching (used in tests). */
    @Value("\${tripventory.places.snapshot-cache-seconds:60}")
    private val cacheSeconds: Long = 0,
    /** Maximum number of core cities included for offline Trip-stop/Check-In picking (curated cities are always kept). */
    @Value("\${tripventory.places.snapshot-max-cities:8000}")
    private val maxCities: Int = DEFAULT_MAX_CITIES,
    private val unesco: UnescoCatalogLoader = UnescoCatalogLoader(),
    private val curatedSights: CuratedSightCatalogLoader = CuratedSightCatalogLoader(),
    private val visitProfiles: VisitProfileCatalogLoader,
    transactionManager: PlatformTransactionManager,
    private val experience: ExperienceCatalogueSource = ExperienceCatalogueSource(),
    private val clock: Clock = Clock.systemUTC(),
) {
    private data class Cached(val snapshot: PlaceSnapshot, val builtAtNanos: Long)

    private data class CacheState(val cached: Cached? = null)

    private val cacheState = AtomicReference(CacheState())
    private val buildLock = Any()
    private val readTransaction = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    fun invalidate() {
        // Do not wait for a read which may still be using the pre-invalidation catalogue.
        cacheState.set(CacheState())
    }

    fun snapshot(): PlaceSnapshot {
        if (cacheSeconds <= 0) return buildInReadTransaction()
        fun stillFresh(state: CacheState): PlaceSnapshot? = state.cached
            ?.takeIf { System.nanoTime() - it.builtAtNanos < cacheSeconds * 1_000_000_000L }
            ?.snapshot

        stillFresh(cacheState.get())?.let { return it }
        return synchronized(buildLock) {
            val state = cacheState.get()
            stillFresh(state)?.let { return@synchronized it }
            val startedAt = System.nanoTime()
            val snapshot = buildInReadTransaction()
            // If an import invalidated during the build, do not republish its older view.
            cacheState.compareAndSet(state, CacheState(Cached(snapshot, startedAt)))
            snapshot
        }
    }

    private fun buildInReadTransaction(): PlaceSnapshot = checkNotNull(readTransaction.execute { buildSnapshot() })

    private fun buildSnapshot(): PlaceSnapshot {
        val catalog = worldSets.catalog
        val curatedIso3 = catalog.topCities.mapTo(HashSet()) { it.iso3 }
        val curatedLowerNames = catalog.topCities.mapTo(HashSet()) { it.name.lowercase() }
        val curatedGeoNamesIds = (catalog.capitals + catalog.topCities).mapNotNullTo(HashSet()) { it.geonameId }

        val experienceSummaries = experienceSummaries(LocalDate.now(clock))
        val attractions = repository.loadWorldSetAttractions().map { toAttractionRecord(it, experienceSummaries) }
        val rawCities = repository.loadCuratedAndTopCities(curatedIso3, curatedLowerNames, curatedGeoNamesIds, maxCities)
        val cities = buildCityRecords(deduplicateShadowedCities(rawCities), catalog)

        val places = (attractions + cities).sortedWith(
            compareBy<PlaceSnapshotRecord>({ it.entityType }, { it.name.lowercase() }, { it.geoEntityId })
        )
        val edition = ExploreEdition(
            attractions.count { it.lifecycleStatus == "ACTIVE" && it.explore?.cataloguePublished != false },
            unesco.kindsByRef.mapValues { it.value.name }.toSortedMap(),
            curatedSights.catalogs.associate { catalog ->
                catalog.collectionCode to catalog.entries.map { it.geoEntityId.toString() }.sorted()
            }.toSortedMap(),
            visitProfiles.bundle.version
        )
        return PlaceSnapshot(versionOf(places, edition), places, edition)
    }

    /** Compact visit facts of the bound places. Broken guide content must not take the offline catalogue down. */
    private fun experienceSummaries(today: LocalDate): Map<UUID, ExperienceSummaryDto> = try {
        experience.boundEntityIds.mapNotNull { id ->
            experience.buildGuide(id, "en", today)?.toCompactSummary()?.let { id to it }
        }.toMap()
    } catch (e: ExperienceContentException) {
        log.error("Place snapshot omits experience summaries: {}", e.message)
        emptyMap()
    }

    private fun toAttractionRecord(
        row: AttractionSnapshotRow,
        experienceSummaries: Map<UUID, ExperienceSummaryDto>,
    ): PlaceSnapshotRecord {
        val countries = row.parentCountries.distinctBy { it.geoEntityId }.sortedBy { it.name }
        val singleCountry = countries.singleOrNull()
        val countryIso3s = countries.mapNotNull { it.iso3 }.distinct().sorted()
        val countryRarity = CountryRarity.mostAccessible(countries.map(::countryRarityOf))
        val rarity = PlaceRarity.of(
            PlaceRarityInputs(
                annualVisitors = row.annualVisitors,
                visitorsSource = row.visitorsSource,
                countryRarity = countryRarity,
                nearestHubKm = row.nearestHubKm,
                elevationMeters = row.elevationMeters,
                isRoadlessIsland = row.isRoadlessIsland
            )
        ).takeIf { it.basis == PlaceRarityBasis.CITED_VISITORS || it.because != NO_DATA_BECAUSE }

        val sets = buildSet {
            addAll(row.worldSetCodes)
            if (!row.unescoRef.isNullOrBlank()) add(UNESCO_SET_CODE)
        }.sorted()

        return PlaceSnapshotRecord(
            geoEntityId = row.geoEntityId,
            entityType = "ATTRACTION",
            name = row.name,
            countryName = countries.map { it.name }.distinct().joinToString(", ").ifBlank { null },
            countryIso3 = singleCountry?.iso3,
            lifecycleStatus = row.lifecycleStatus,
            latitude = row.latitude,
            longitude = row.longitude,
            categoryCode = row.categoryCode,
            rarityTier = rarity?.tier,
            withinCityBoundaryParentId = row.withinCityBoundaryParentId,
            parentCountryIds = countries.map { it.geoEntityId }.sorted(),
            worldSetCodes = sets,
            searchRank = null,
            explore = withAutoVisit(row, countries, countryIso3s).copy(
                experience = experienceSummaries[row.geoEntityId].takeIf { row.lifecycleStatus == "ACTIVE" }
            )
        )
    }

    /** Resolves the reviewed automatic-visit mode; only a non-`OFF` place ships its profile geometry (TV-819). */
    private fun withAutoVisit(row: AttractionSnapshotRow, countries: List<SnapshotCountryParent>, countryIso3s: List<String>): ExploreMetadata {
        val bundle = visitProfiles.bundle
        val resolved = bundle.resolve(
            VisitPlaceFacts(
                geoEntityId = row.geoEntityId.toString(),
                lifecycleStatus = row.lifecycleStatus,
                categoryCode = row.categoryCode,
                unescoKind = row.unescoRef?.let { unesco.kindsByRef[it]?.name },
                countryCount = countries.size,
                componentCount = row.explore.componentPoints.size
            )
        )
        return row.explore.copy(
            countryIso3s = countryIso3s,
            continentCodes = countryIso3s.mapNotNull { continents.assignmentOf(it)?.productContinent?.name }.distinct().sorted(),
            unescoRef = row.unescoRef,
            profileVersion = bundle.version,
            autoVisit = resolved.mode.name,
            // The detector has no class table. Export the stricter thresholds without
            // changing the reviewed profile's identity, version or geometry.
            visitProfile = resolved.profile?.takeIf { resolved.mode != AutoVisitMode.OFF }?.copy(
                dwellSeconds = resolved.dwellSeconds,
                maxAccuracyM = resolved.maxAccuracyM,
                maxSpeedMps = resolved.maxSpeedMps
            )
        )
    }

    private fun buildCityRecords(
        cities: List<CitySnapshotRow>,
        catalog: WorldSetCatalog
    ): List<PlaceSnapshotRecord> {
        val curated = mutableListOf<PlaceSnapshotRecord>()
        val nonCurated = mutableListOf<PlaceSnapshotRecord>()

        for (city in cities) {
            val countries = city.parentCountries.distinctBy { it.geoEntityId }.sortedBy { it.name }
            val singleCountry = countries.singleOrNull()
            val iso3s = countries.mapNotNull { it.iso3 }
            val foldedNames = setOf(PlaceSearchIndex.fold(city.canonicalName), PlaceSearchIndex.fold(city.displayName))
            val isCapital = catalog.isNationalCapital(iso3s, city.geoNamesIds)
            val isTopCity = catalog.isTopCity(iso3s, city.geoNamesIds, foldedNames)

            val worldSetCodes = buildList {
                if (isCapital) add(NATIONAL_CAPITALS_SET_CODE)
                if (isTopCity) add(WORLD_TOP_CITIES_SET_CODE)
            }
            // OD-11: only National Capitals and World Top Cities 250 carry a rarity tier; every other city stays null.
            val countryRarity = singleCountry?.let(::countryRarityOf)
            val rarityTier = if (countryRarity != null) {
                CityRarity.of(isCapital, isTopCity, PlaceRarityInputs(countryRarity = countryRarity))?.tier
            } else null

            val record = PlaceSnapshotRecord(
                geoEntityId = city.geoEntityId,
                entityType = "CITY",
                name = city.displayName,
                countryName = countries.map { it.name }.distinct().joinToString(", ").ifBlank { null },
                countryIso3 = singleCountry?.iso3,
                lifecycleStatus = city.lifecycleStatus,
                latitude = city.latitude,
                longitude = city.longitude,
                categoryCode = null,
                rarityTier = rarityTier,
                withinCityBoundaryParentId = null,
                parentCountryIds = countries.map { it.geoEntityId }.sorted(),
                worldSetCodes = worldSetCodes,
                searchRank = city.population,
                localizedNames = city.localizedNames
            )
            if (worldSetCodes.isNotEmpty()) curated += record else nonCurated += record
        }

        val remainingSlots = (maxCities - curated.size).coerceAtLeast(0)
        val trimmedNonCurated = nonCurated
            .sortedWith(compareByDescending<PlaceSnapshotRecord> { it.searchRank ?: -1L }.thenBy { it.name.lowercase() }.thenBy { it.geoEntityId })
            .take(remainingSlots)
        return curated + trimmedNonCurated
    }

    /**
     * Drops non-GeoNames fixture/airport twin cities when a canonical GeoNames CITY exists in the same country
     * with the same lowercase name (matches `JdbcPlaceSearchRepository` shadowing rules).
     */
    private fun deduplicateShadowedCities(cities: List<CitySnapshotRow>): List<CitySnapshotRow> {
        val geoNamesKeys = HashSet<Pair<UUID, String>>()
        cities.filter { it.geoNamesIds.isNotEmpty() }.forEach { city ->
            val keyName = city.canonicalName.lowercase()
            city.parentCountries.forEach { country -> geoNamesKeys += country.geoEntityId to keyName }
        }
        return cities.filter { city ->
            if (city.geoNamesIds.isNotEmpty()) return@filter true
            val keyName = city.canonicalName.lowercase()
            city.parentCountries.none { country -> (country.geoEntityId to keyName) in geoNamesKeys }
        }
    }

    private fun countryRarityOf(country: SnapshotCountryParent): RarityTier? {
        val visitors = TouristArrivals.of(country.iso2, country.mapKey?.takeIf(String::isNotBlank)) ?: return null
        return CountryRarity.of(visitors)?.tier
    }

    companion object {
        const val DEFAULT_MAX_CITIES = 8_000
        private val log = org.slf4j.LoggerFactory.getLogger(PlaceSnapshotService::class.java)
        const val NATIONAL_CAPITALS_SET_CODE = "NATIONAL_CAPITALS"
        const val WORLD_TOP_CITIES_SET_CODE = "WORLD_TOP_CITIES_250"
        const val UNESCO_SET_CODE = "UNESCO_SITES"
        private const val NO_DATA_BECAUSE = "no visitor figure or accessibility data"
        private val continents by lazy { ContinentCatalogLoader.loadResource() }

        /** First 16 hex characters of SHA-256 over every snapshot field so any catalogue change changes the ETag. */
        fun versionOf(places: List<PlaceSnapshotRecord>, edition: ExploreEdition? = null): String {
            val digest = MessageDigest.getInstance("SHA-256")
            if (edition != null) digest.update(edition.encoded().toByteArray(Charsets.UTF_8))
            places.forEach { p ->
                listOf(
                    p.geoEntityId, p.entityType, p.name, p.countryName, p.countryIso3,
                    p.lifecycleStatus, p.latitude, p.longitude, p.categoryCode, p.rarityTier?.name,
                    p.withinCityBoundaryParentId, p.parentCountryIds.joinToString(","),
                    p.worldSetCodes.joinToString(","), p.searchRank, p.explore?.encoded()
                ).forEach { field ->
                    val encoded = field?.toString()?.let { "=${it.length}:$it" } ?: "~"
                    digest.update(encoded.toByteArray(Charsets.UTF_8))
                    digest.update(0x1f)
                }
                if (p.localizedNames.isNotEmpty()) {
                    // Length-frame keys and values; Map.toString() is ambiguous for names containing commas or equals.
                    digest.update("names:${p.localizedNames.size}:".toByteArray(Charsets.UTF_8))
                    p.localizedNames.toSortedMap().forEach { (language, name) ->
                        for (value in listOf(language, name)) {
                            digest.update("${value.length}:$value".toByteArray(Charsets.UTF_8))
                            digest.update(0x1f)
                        }
                    }
                }
                digest.update('\n'.code.toByte())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}
