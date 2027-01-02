package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.tripventory.compose.telemetry.createFunnelHttpClient
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A linked map credit, for example "OpenStreetMap contributors". Saved with a region so it never loses it. */
@Serializable
internal data class TileCredit(val name: String, val url: String)

/** What the reviewed terms say about saving maps. Only [Permitted] carries a way to download them. */
internal sealed interface OfflineRegionTerms {
    /** [decision] names the owner decision or review that rules it out. */
    class Prohibited(val decision: String) : OfflineRegionTerms

    class Permitted(
        val reviewedAt: Instant,
        val expiresAt: Instant,
        val maxAge: Duration,
        val catalogue: OfflineCountryCatalogue,
        val reader: OfflinePackReader,
        /** Usual size of one request. */
        val batchBytes: Int = 1024 * 1024,
    ) : OfflineRegionTerms {
        init { require(maxAge.isPositive() && reviewedAt < expiresAt) }
    }
}

internal class OfflineTileSource(
    val id: String,
    /** A new edition or new terms get a new value, which retires regions saved under the old one. */
    val edition: String,
    val credits: List<TileCredit>,
    val terms: OfflineRegionTerms,
) {
    init { require(credits.isNotEmpty()) }

    /** Checked before planning, before every request and before drawing. */
    fun permitted(now: Instant): OfflineRegionTerms.Permitted? =
        (terms as? OfflineRegionTerms.Permitted)?.takeIf { now >= it.reviewedAt && now < it.expiresAt }
}

/**
 * Sources reviewed for offline maps. CARTO is listed as prohibited on purpose: its terms rule out bulk downloads
 * and saved areas (TV-888, condition 2). The country files are our own, drawn from OpenStreetMap by
 * `scripts/map-tiles` (OD-66, OD-67); the data licence (ODbL) allows saving them as long as the credit stays.
 * Without a published edition the feature stays hidden and nothing can be downloaded.
 */
internal object OfflineTileSources {
    val OsmCredit = TileCredit("OpenStreetMap contributors", OsmTileProvider.ATTRIBUTION_OSM_URL)
    val CartoCredits: List<TileCredit> = listOf(OsmCredit, TileCredit("CARTO", OsmTileProvider.ATTRIBUTION_CARTO_URL))

    fun reviewed(
        catalogue: OfflineCountryCatalogue?, newClient: () -> HttpClient = {
            createFunnelHttpClient {
                followRedirects = false
                expectSuccess = false
                // The same isolated factory as Earth tiles, with bounded time for a larger
                // static pack. No Darwin shared cookie storage or URL cache.
                install(HttpTimeout) {
                    connectTimeoutMillis = 10_000
                    requestTimeoutMillis = 60_000
                    socketTimeoutMillis = 30_000
                }
            }
        },
    ): List<OfflineTileSource> = listOf(
        OfflineTileSource(
            id = "carto-dark",
            edition = "terms-2026-09-29",
            credits = CartoCredits,
            terms = OfflineRegionTerms.Prohibited("TV-888 condition 2: no area download or offline pack"),
        ),
        ownCountries(catalogue, newClient),
    )

    private fun ownCountries(catalogue: OfflineCountryCatalogue?, newClient: () -> HttpClient): OfflineTileSource {
        val reader by lazy { KtorOfflinePackReader(newClient(), checkNotNull(catalogue)) }
        return OfflineTileSource(
            id = "tripventory-countries",
            edition = catalogue?.edition ?: "unpublished",
            credits = listOf(OsmCredit),
            terms = when {
                catalogue == null || !catalogue.isPinned ->
                    OfflineRegionTerms.Prohibited("TV-834: no reviewed edition is published yet")
                catalogue.usesRelay && !offlineMapRelayOriginAllowed() ->
                    OfflineRegionTerms.Prohibited("TV-834: the release relay is available only at the production origin")
                else -> OfflineRegionTerms.Permitted(
                    reviewedAt = Instant.parse(if (catalogue.usesRelay) "2027-01-02T00:00:00Z" else "2026-12-31T00:00:00Z"),
                    expiresAt = Instant.parse("2036-12-31T00:00:00Z"),
                    maxAge = 365.days, // roads change slowly; a yearly download keeps the map honest
                    catalogue = catalogue,
                    reader = { key, from, length -> reader.read(key, from, length) },
                    // Larger verified ranges reduce ordinary relay throttling. The
                    // existing 3 MiB absolute range cap and tile-boundary rules still apply.
                    batchBytes = if (catalogue.usesRelay) OFFLINE_PACK_MAX_RANGE_BYTES else 1024 * 1024,
                )
            },
        )
    }
}
