package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readRemaining
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One downloadable country, as listed in the bundled index. Built by `scripts/map-tiles/pack.py`. */
internal class OfflineCountryPack(
    val key: String,
    /** Bytes before the first tile. */
    val headBytes: Int,
    val levels: List<Level>,
    /** The largest cities, which the pack shows in full detail. */
    val cities: List<String>,
    val cityCount: Int,
) {
    class Level(val zoom: Int, val tiles: Int, val bytes: Long) {
        /** What the level takes on the device: tiles are kept as text, each with a short header. */
        val storedBytes: Long get() = bytes * 4 / 3 + tiles * STORED_HEADER_BYTES
    }

    init { require(headBytes > 8 && levels.isNotEmpty()) }

    /** The finest level that fits the device as a whole pack. Browsers keep less than phones. */
    fun detailFor(limit: Long): Int? {
        var zoom: Int? = null
        var stored = 0L
        var tiles = 0
        for (level in levels) {
            stored += level.storedBytes
            tiles += level.tiles
            if (stored > limit || tiles > MAX_OFFLINE_REGION_TILES) break
            zoom = level.zoom
        }
        return zoom
    }

    fun storedBytes(throughZoom: Int): Long = levels.filter { it.zoom <= throughZoom }.sumOf { it.storedBytes }

    private companion object {
        const val STORED_HEADER_BYTES = 64L
    }
}

/** The published edition: where the country files are and what each holds. Empty until an edition is published. */
internal class OfflineCountryCatalogue(val baseUrl: String, val packs: Map<String, OfflineCountryPack>) {
    val edition: String get() = baseUrl.substringAfterLast('/')

    companion object {
        @Serializable
        private data class Index(val baseUrl: String? = null, val countries: Map<String, Entry> = emptyMap())

        @Serializable
        private data class Entry(
            val head: Int, val levels: List<List<Long>>, val cities: List<String> = emptyList(), val cityCount: Int = 0,
        )

        private val json = Json { ignoreUnknownKeys = true }

        fun decode(text: String): OfflineCountryCatalogue? {
            val index = json.decodeFromString(Index.serializer(), text)
            val baseUrl = index.baseUrl?.trimEnd('/')?.takeIf { it.startsWith("https://") && index.countries.isNotEmpty() } ?: return null
            return OfflineCountryCatalogue(baseUrl, index.countries.mapValues { (key, entry) ->
                OfflineCountryPack(key, entry.head, entry.levels.map { (zoom, tiles, bytes) ->
                    OfflineCountryPack.Level(zoom.toInt(), tiles.toInt(), bytes)
                }, entry.cities, entry.cityCount)
            })
        }

        suspend fun bundled(): OfflineCountryCatalogue? =
            decode(readBundledResourceBytes("files/map/offline_countries.json").decodeToString())
    }
}

/** The start of a country file: which tiles it holds and where each one begins. */
internal class OfflinePackHead(val plan: TilePlan, val sizes: List<Int>, headBytes: Int) {
    private val starts = LongArray(sizes.size + 1).also { starts ->
        starts[0] = headBytes.toLong()
        for (i in sizes.indices) starts[i + 1] = starts[i] + sizes[i]
    }

    fun start(index: Int): Long = starts[index]

    /** Neighbouring tiles of [missing] joined into requests of about [target] bytes. */
    fun batches(missing: List<Int>, target: Int): List<IntRange> {
        val batches = mutableListOf<IntRange>()
        for (index in missing) {
            val last = batches.lastOrNull()
            if (last != null && last.last + 1 == index && starts[index + 1] - starts[last.first] <= target) {
                batches[batches.lastIndex] = last.first..index
            } else batches += index..index
        }
        return batches
    }

    companion object {
        @Serializable
        private data class Header(val runs: List<List<Int>>, val sizes: List<Int>)

        /** Null when the bytes are not the beginning of a country file. */
        fun decode(bytes: ByteArray): OfflinePackHead? = runCatching {
            require(bytes.size > 8 && bytes.decodeToString(0, 4) == "TVP1")
            val length = (4..7).fold(0) { value, at -> (value shl 8) or (bytes[at].toInt() and 0xFF) }
            require(length == bytes.size - 8)
            val header = Json.decodeFromString(Header.serializer(), bytes.decodeToString(8, bytes.size))
            val plan = TilePlan(header.runs.map { (z, y, x0, x1) -> TileRun(z, y, x0, x1) })
            require(plan.size == header.sizes.size && header.sizes.all { it in 1..MAX_TILE_BYTES })
            OfflinePackHead(plan, header.sizes, bytes.size)
        }.getOrNull()
    }
}

/** Reads [length] bytes of a country file from [from]. */
internal fun interface OfflinePackReader {
    suspend fun read(key: String, from: Long, length: Int): TileFetchResult
}

/** Requests carry the country file and byte range only: no account, cookie or location. */
internal class KtorOfflinePackReader(private val client: HttpClient, private val baseUrl: String) : OfflinePackReader {
    override suspend fun read(key: String, from: Long, length: Int): TileFetchResult = try {
        client.prepareGet("$baseUrl/$key.pack") {
            header(HttpHeaders.Range, "bytes=$from-${from + length - 1}")
        }.execute { response ->
            when (response.status) {
                HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> TileFetchResult.Denied(response.status.value)
                // A server that ignores the range would send the whole country: do not read it.
                HttpStatusCode.PartialContent -> {
                    val bytes = response.bodyAsChannel().readRemaining(length + 1L).readByteArray()
                    if (bytes.size == length) TileFetchResult.Ok(bytes) else TileFetchResult.Transient
                }
                else -> TileFetchResult.Transient
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        TileFetchResult.Transient
    }
}
