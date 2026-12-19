package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess

/**
 * Qualified CARTO Basemaps raster source (TV-888, OD-38). Tripventory is the controller and CARTO the
 * processor, so a request carries only the free key and the platform's default headers:
 * no cookies, auth, account or place identifiers (condition 4).
 */
internal data class OsmTileProvider(
    val apiKey: String,
    val style: String = DARK_STYLE,
    val retina: Boolean = true,
) {
    fun url(tile: TileKey): String {
        val subdomain = SUBDOMAINS[(tile.x + tile.y).mod(SUBDOMAINS.length)]
        val scale = if (retina) "@2x" else ""
        return "https://$subdomain.basemaps.cartocdn.com/$style/${tile.z}/${tile.x}/${tile.y}$scale.png?key=$apiKey"
    }

    companion object {
        const val DARK_STYLE: String = "dark_all"
        const val ATTRIBUTION_OSM_URL: String = "https://www.openstreetmap.org/copyright"
        const val ATTRIBUTION_CARTO_URL: String = "https://carto.com/attribution/"
        private const val SUBDOMAINS: String = "abcd"

        /** Uses `@1x` tiles below density 1.5, `@2x` otherwise. */
        fun forDensity(apiKey: String?, density: Float): OsmTileProvider? =
            apiKey?.trim()?.takeIf { it.isNotEmpty() }?.let { OsmTileProvider(it, retina = density >= 1.5f) }
    }
}

/**
 * Host-supplied runtime configuration (key injected at run time, never committed). Null means `ATLAS`
 * only. Native hosts leave it unset until platform key restrictions are verified (TV-888 key row).
 */
object OsmBasemapRuntime {
    var tileKey: String? = null
        private set

    fun configure(key: String?) {
        tileKey = key?.trim()?.takeIf { it.isNotEmpty() }
    }
}

internal sealed interface TileFetchResult {
    class Ok(val bytes: ByteArray) : TileFetchResult

    /** HTTP 401/403/429, watermark or revocation: provider off for the session, `ATLAS` takes over. */
    data class Denied(val status: Int) : TileFetchResult

    /** Offline, DNS, 5xx, 404 or oversized body: retry later, `ATLAS` shows meanwhile. */
    data object Transient : TileFetchResult
}

internal fun interface OsmTileFetcher {
    suspend fun fetch(url: String): TileFetchResult
}

internal const val MAX_TILE_BYTES: Int = 2 * 1024 * 1024

internal class KtorOsmTileFetcher(private val client: HttpClient) : OsmTileFetcher {
    override suspend fun fetch(url: String): TileFetchResult = try {
        val response = client.get(url)
        val status = response.status.value
        when {
            status == 401 || status == 403 || status == 429 -> TileFetchResult.Denied(status)
            !response.status.isSuccess() -> TileFetchResult.Transient
            else -> response.bodyAsBytes().let {
                if (it.isEmpty() || it.size > MAX_TILE_BYTES) TileFetchResult.Transient else TileFetchResult.Ok(it)
            }
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        TileFetchResult.Transient
    }
}
