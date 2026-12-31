package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.tripventory.shared.explore.GeoBounds
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A linked map credit, for example "OpenStreetMap contributors". Saved with a region so it never loses it. */
@Serializable
internal data class TileCredit(val name: String, val url: String)

/** Fetches one tile of a permitted source. */
internal fun interface OfflineTileFetcher {
    suspend fun fetch(key: TileKey): TileFetchResult
}

/** What the reviewed terms say about saving an area. Only [Permitted] carries a way to fetch tiles. */
internal sealed interface OfflineRegionTerms {
    /** [decision] names the owner decision or review that rules it out. */
    class Prohibited(val decision: String) : OfflineRegionTerms

    class Permitted(
        val reviewedAt: Instant,
        val expiresAt: Instant,
        val maxTiles: Int,
        val maxAge: Duration,
        val maxConcurrent: Int,
        val fetcher: OfflineTileFetcher,
    ) : OfflineRegionTerms {
        init {
            require(maxTiles > 0 && maxConcurrent > 0 && maxAge.isPositive() && reviewedAt < expiresAt)
        }
    }
}

/** The only area a source has tiles for. Nothing outside [bounds] is ever requested. */
internal class OfflineCoverage(val bounds: GeoBounds, val territoryKeys: Set<String>) {
    init { require(!bounds.crossesAntimeridian && territoryKeys.isNotEmpty()) }

    /** The part of [view] that has tiles, or null when they do not meet. */
    fun clip(view: GeoBounds): GeoBounds? {
        if (!view.intersects(bounds)) return null
        // A view across the antimeridian is wider than any single covered area on one of its sides.
        if (view.crossesAntimeridian) return bounds
        return GeoBounds(
            south = maxOf(view.south, bounds.south), west = maxOf(view.west, bounds.west),
            north = minOf(view.north, bounds.north), east = minOf(view.east, bounds.east),
        )
    }
}

internal class OfflineTileSource(
    val id: String,
    /** A new edition or new terms get a new value, which retires regions saved under the old one. */
    val edition: String,
    val credits: List<TileCredit>,
    val maxZoom: Int,
    /** Usual PNG size, used for the size shown before a download and for choosing the detail level. */
    val typicalTileBytes: Int,
    val terms: OfflineRegionTerms,
    /** Null when the source covers the whole world. */
    val coverage: OfflineCoverage? = null,
) {
    init { require(credits.isNotEmpty() && typicalTileBytes > 0) }

    /** Checked before planning, before every tile request and before drawing. */
    fun permitted(now: Instant): OfflineRegionTerms.Permitted? =
        (terms as? OfflineRegionTerms.Permitted)?.takeIf { now >= it.reviewedAt && now < it.expiresAt }
}

/**
 * Tile sources reviewed for offline regions. CARTO is listed as prohibited on purpose: its terms rule out bulk
 * downloads and saved areas (TV-888, condition 2). [PolandTiles] are our own. With no permitted entry the feature
 * stays hidden and nothing can be fetched. Adding one needs a recorded owner decision.
 */
internal object OfflineTileSources {
    val CartoCredits: List<TileCredit> = listOf(
        TileCredit("OpenStreetMap contributors", OsmTileProvider.ATTRIBUTION_OSM_URL),
        TileCredit("CARTO", OsmTileProvider.ATTRIBUTION_CARTO_URL),
    )

    val reviewed: List<OfflineTileSource> = listOf(
        OfflineTileSource(
            id = "carto-dark",
            edition = "terms-2026-09-29",
            credits = CartoCredits,
            maxZoom = OSM_MAX_TILE_ZOOM,
            typicalTileBytes = 35_000,
            terms = OfflineRegionTerms.Prohibited("TV-888 condition 2: no area download or offline pack"),
        ),
        PolandTiles.source(PolandTiles.BASE_URL),
    )
}

/**
 * Our own tiles for Poland, drawn from OpenStreetMap by `scripts/map-tiles` (OD-66). The data licence (ODbL)
 * allows saving them on a device as long as the credit stays.
 */
internal object PolandTiles {
    /** Where the published tiles live, ending in the edition. Null until they are published: then the feature is hidden. */
    val BASE_URL: String? = null

    /** Same box as `REGIONS["poland"]` in `scripts/map-tiles/render.py`; every tile touching it exists. */
    val COVERAGE = OfflineCoverage(GeoBounds(south = 48.95, west = 14.07, north = 54.9, east = 24.2), setOf("POL"))

    fun source(baseUrl: String?, newClient: () -> HttpClient = { HttpClient() }): OfflineTileSource {
        val fetcher by lazy { KtorOsmTileFetcher(newClient(), expectedTilePx = 512) }
        return OfflineTileSource(
            id = "tripventory-poland",
            edition = baseUrl?.substringAfterLast('/') ?: "unpublished",
            credits = listOf(TileCredit("OpenStreetMap contributors", OsmTileProvider.ATTRIBUTION_OSM_URL)),
            maxZoom = 13,
            typicalTileBytes = 60_000, // measured: 23-51 KB on average per zoom level, about 60 KB in cities
            terms = if (baseUrl == null) {
                OfflineRegionTerms.Prohibited("TV-834: our Poland tiles are not published yet")
            } else {
                OfflineRegionTerms.Permitted(
                    reviewedAt = Instant.parse("2026-12-31T00:00:00Z"),
                    expiresAt = Instant.parse("2036-12-31T00:00:00Z"),
                    maxTiles = MAX_OFFLINE_REGION_TILES,
                    maxAge = 365.days, // roads change slowly; a yearly download keeps the map honest
                    maxConcurrent = 4,
                    fetcher = { key -> fetcher.fetch("$baseUrl/${key.z}/${key.x}/${key.y}.png") },
                )
            },
            coverage = COVERAGE,
        )
    }
}

internal const val SYNTHETIC_REGION_SOURCE = "tripventory-synthetic-regions"

/** Generated local tiles for tests and browser evidence. It has no URL and never uses the network. */
internal fun syntheticRegionSource(now: Instant, fetcher: OfflineTileFetcher): OfflineTileSource = OfflineTileSource(
    id = SYNTHETIC_REGION_SOURCE,
    edition = "test-only",
    credits = listOf(TileCredit("Tripventory test tiles", "https://example.org/synthetic-tiles")),
    maxZoom = 10,
    typicalTileBytes = 4_000,
    terms = OfflineRegionTerms.Permitted(
        reviewedAt = now - 1.days, expiresAt = now + 30.days,
        maxTiles = 400, maxAge = 7.days, maxConcurrent = 4, fetcher = fetcher,
    ),
)
