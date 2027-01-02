package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.io.readByteArray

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
    /** Tile edge in pixels the provider serves for this configuration. */
    val tilePx: Int get() = if (retina) 512 else 256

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

    /**
     * Set once the provider answered 401/403/429 or a limit/watermark response. Lives as long as the
     * process, so recreating a controller (recomposition, density change, re-entering Explore) cannot
     * hammer a revoked or exhausted key; only a different key clears it.
     */
    var providerDenied: Boolean by mutableStateOf(false)
        internal set

    fun configure(key: String?) {
        val next = key?.trim()?.takeIf { it.isNotEmpty() }
        if (next != tileKey) providerDenied = false
        tileKey = next
    }
}

internal sealed interface TileFetchResult {
    class Ok(val bytes: ByteArray) : TileFetchResult

    /** HTTP 401/403/429, watermark or revocation: provider off for the session, `ATLAS` takes over. */
    data class Denied(val status: Int) : TileFetchResult

    /** Own offline-map relay returned 503 with Retry-After. Keep tiles and await an explicit resume. */
    data object RelayPaused : TileFetchResult

    /** Offline, DNS, 5xx, 404 or oversized body: retry later, `ATLAS` shows meanwhile. */
    data object Transient : TileFetchResult
}

internal fun interface OsmTileFetcher {
    suspend fun fetch(url: String): TileFetchResult
}

internal const val MAX_TILE_BYTES: Int = 2 * 1024 * 1024
private const val MAX_TILE_PX: Int = 1024

/** Width/height from a PNG header, or null when it is not a PNG (checked before any decode). */
internal fun pngDimensions(bytes: ByteArray): Pair<Int, Int>? {
    if (bytes.size < 24) return null
    val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    for (i in signature.indices) if (bytes[i] != signature[i]) return null
    fun int(at: Int) = ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
        ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
    val w = int(16)
    val h = int(20)
    return if (w in 1..MAX_TILE_PX && h in 1..MAX_TILE_PX) w to h else null
}

/** Width/height of a saved tile: our own packs hold lossy WebP; PNG is read too. Checked before any decode. */
internal fun tileDimensions(bytes: ByteArray): Pair<Int, Int>? = webpDimensions(bytes) ?: pngDimensions(bytes)

/** Only a plain lossy key frame: no alpha, animation or metadata, and the whole file must be there. */
private fun webpDimensions(bytes: ByteArray): Pair<Int, Int>? {
    if (bytes.size < 32 || bytes.decodeToString(0, 4) != "RIFF" || bytes.decodeToString(8, 16) != "WEBPVP8 ") return null
    fun little(at: Int, count: Int) = (0 until count).fold(0) { value, i -> value or ((bytes[at + i].toInt() and 0xFF) shl (8 * i)) }
    if (little(4, 4) != bytes.size - 8 || little(23, 3) != 0x2A019D) return null
    val frame = little(16, 4)
    if (frame < 10 || frame > bytes.size - 20 || frame + (frame and 1) != bytes.size - 20) return null
    val tag = little(20, 3)
    // Only a displayed key frame, with its first partition inside the actual VP8 chunk.
    if (tag and 1 != 0 || tag and 16 == 0 || 10 + (tag ushr 5) >= frame) return null
    val w = little(26, 2)
    val h = little(28, 2)
    return if (w in 1..MAX_TILE_PX && h in 1..MAX_TILE_PX) w to h else null
}

/**
 * Reads at most [MAX_TILE_BYTES] (streamed, so an oversized body is never held in memory). A 200 that
 * is not a PNG tile of the provider's exact size (an HTML/JSON limit page, a different-sized
 * watermark or placeholder) is treated as a denial: fail closed to `ATLAS`. CARTO documents no
 * stable machine-readable watermark signal, so this is the conservative proxy for TV-888 cond. 1.
 */
internal class KtorOsmTileFetcher(
    private val client: HttpClient,
    private val expectedTilePx: Int = 512,
) : OsmTileFetcher {
    override suspend fun fetch(url: String): TileFetchResult = try {
        client.prepareGet(url).execute { response ->
            val status = response.status.value
            val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            when {
                status == 401 || status == 403 || status == 429 -> TileFetchResult.Denied(status)
                !response.status.isSuccess() -> TileFetchResult.Transient
                declared != null && declared > MAX_TILE_BYTES -> TileFetchResult.Transient
                else -> {
                    val type = response.headers[HttpHeaders.ContentType]?.let { ContentType.parse(it) }
                    val bytes = response.bodyAsChannel().readRemaining(MAX_TILE_BYTES + 1L).readByteArray()
                    val size = pngDimensions(bytes)
                    when {
                        bytes.isEmpty() || bytes.size > MAX_TILE_BYTES -> TileFetchResult.Transient
                        type != null && !type.match(ContentType.Image.PNG) -> TileFetchResult.Denied(status)
                        size == null || size.first != expectedTilePx || size.second != expectedTilePx ->
                            TileFetchResult.Denied(status)
                        else -> TileFetchResult.Ok(bytes)
                    }
                }
            }
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        TileFetchResult.Transient
    }
}
