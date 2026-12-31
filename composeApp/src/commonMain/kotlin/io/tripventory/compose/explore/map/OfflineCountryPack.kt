package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.telemetry.applyFunnelPrivacy
import io.tripventory.shared.common.contentSha256Hex
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One downloadable country, as listed in the bundled index. Built by `scripts/map-tiles/pack.py`. */
// One verified bounded range at a time; never read an entire country response.
private const val MAX_RANGE_BYTES = 3 * 1024 * 1024
private const val MAX_HEAD_BYTES = 2 * 1024 * 1024
private val digestPattern = Regex("[a-f0-9]{64}")
private val countryPattern = Regex("[A-Z][A-Z_]{1,39}")
private val datePattern = Regex("20[0-9]{6}")
private val bucketPattern = Regex("[a-z0-9][a-z0-9._-]{1,61}[a-z0-9]")

internal class OfflineCountryPack(
    val key: String,
    /** Bytes before the first tile. */
    val headBytes: Int,
    val levels: List<Level>,
    /** The largest cities, which the pack shows in full detail. */
    val cities: List<String>,
    val cityCount: Int,
    val headSha256: String? = null,
    val packBytes: Long? = null,
    val packSha256: String? = null,
) {
    class Level(val zoom: Int, val tiles: Int, val bytes: Long) {
        /** What the level takes on the device: tiles are kept as text, each with a short header. */
        val storedBytes: Long get() = bytes * 4 / 3 + tiles * (STORED_HEADER_BYTES + 3)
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
internal class OfflineCountryCatalogue(
    val baseUrl: String,
    val packs: Map<String, OfflineCountryPack>,
    val approvedBucket: String? = null,
    private val indexSha256: String? = null,
) {
    val sourceEdition: String get() = baseUrl.substringAfterLast('/')
    val edition: String get() = indexSha256?.let { "$sourceEdition:$it" } ?: sourceEdition
    val isPinned: Boolean get() = approvedBucket?.matches(bucketPattern) == true &&
        sourceEdition.matches(datePattern) && baseUrl == "https://storage.googleapis.com/$approvedBucket/countries/$sourceEdition" &&
        packs.size in 1..254 && packs.values.sumOf { it.packBytes ?: 0L } <= 16_000_000_000L && packs.all { (key, pack) ->
            key.matches(countryPattern) && pack.headSha256?.matches(digestPattern) == true &&
                pack.packSha256?.matches(digestPattern) == true &&
                pack.packBytes == pack.headBytes.toLong() + pack.levels.sumOf { it.bytes }
        }

    companion object {
        @Serializable
        private data class Index(
            val baseUrl: String? = null, val approvedBucket: String? = null,
            val countries: Map<String, Entry> = emptyMap(),
        )

        @Serializable
        private data class Entry(
            val head: Int, val levels: List<List<Long>>, val cities: List<String> = emptyList(), val cityCount: Int = 0,
            val headSha256: String? = null, val packBytes: Long? = null, val packSha256: String? = null, val edition: String? = null,
        )

        private val json = Json { ignoreUnknownKeys = true }

        fun decode(text: String): OfflineCountryCatalogue? = runCatching {
            val index = json.decodeFromString(Index.serializer(), text)
            val baseUrl = checkNotNull(index.baseUrl)
            val edition = baseUrl.substringAfterLast('/')
            val packs = index.countries.mapValues { (key, entry) ->
                require(entry.head in 9..MAX_HEAD_BYTES && entry.edition == edition)
                require(entry.levels.isNotEmpty() && entry.levels.all { it.size == 3 && it[0] in 3..13 && it[1] in 1..MAX_OFFLINE_REGION_TILES.toLong() && it[2] in 1..it[1] * MAX_TILE_BYTES })
                require(entry.levels.map { it[0] } == (3L..entry.levels.last()[0]).toList())
                require(entry.levels.sumOf { it[1] } <= MAX_OFFLINE_REGION_TILES)
                OfflineCountryPack(key, entry.head, entry.levels.map { (zoom, tiles, bytes) ->
                    OfflineCountryPack.Level(zoom.toInt(), tiles.toInt(), bytes)
                }, entry.cities, entry.cityCount, entry.headSha256, entry.packBytes, entry.packSha256)
            }
            OfflineCountryCatalogue(baseUrl, packs, index.approvedBucket, contentSha256Hex(text.encodeToByteArray()))
                .takeIf { it.isPinned }
        }.getOrNull()

        suspend fun bundled(): OfflineCountryCatalogue? =
            decode(readBundledResourceBytes("files/map/offline_countries.json").decodeToString())
    }
}

/** TVP1 range-pack header. Legacy synthetic fixtures omit identity and hashes; real GCS content may not. */
internal class OfflinePackHead(
    val plan: TilePlan, val sizes: List<Int>, headBytes: Int,
    val hashes: List<String> = emptyList(),
    val key: String? = null, val edition: String? = null,
) {
    private val starts = LongArray(sizes.size + 1).also { starts ->
        starts[0] = headBytes.toLong()
        for (i in sizes.indices) starts[i + 1] = starts[i] + sizes[i]
    }
    fun start(index: Int): Long = starts[index]

    fun batches(missing: List<Int>, target: Int): List<IntRange> {
        require(missing.all { it in sizes.indices } && missing == missing.distinct().sorted())
        val batches = mutableListOf<IntRange>()
        val bounded = minOf(target, MAX_RANGE_BYTES)
        for (index in missing) {
            val last = batches.lastOrNull()
            if (last != null && last.last + 1 == index && starts[index + 1] - starts[last.first] <= bounded) {
                batches[batches.lastIndex] = last.first..index
            } else batches += index..index
        }
        return batches
    }

    companion object {
        @Serializable
        private data class Header(
            val runs: List<List<Int>>, val sizes: List<Int>, val hashes: List<String> = emptyList(),
            val key: String? = null, val edition: String? = null,
        )
        fun decode(bytes: ByteArray): OfflinePackHead? = runCatching {
            require(bytes.size in 9..MAX_HEAD_BYTES && bytes.decodeToString(0, 4) == "TVP1")
            val length = (4..7).fold(0) { value, at -> (value shl 8) or (bytes[at].toInt() and 0xFF) }
            require(length == bytes.size - 8)
            val h = Json.decodeFromString(Header.serializer(), bytes.decodeToString(8, bytes.size))
            val runs = h.runs.map { values ->
                require(values.size == 4)
                val (z, y, x0, x1) = values
                require(z in 3..13 && y in 0 until (1 shl z) && x0 in 0 until (1 shl z) && x1 in x0 until (1 shl z))
                TileRun(z, y, x0, x1)
            }
            require(runs.sumOf { (it.x1 - it.x0 + 1).toLong() } in 1..MAX_OFFLINE_REGION_TILES.toLong())
            val plan = TilePlan(runs)
            val keys = plan.keys()
            require(keys == keys.distinct().sortedWith(compareBy({ it.z }, { it.y }, { it.x })))
            require(plan.size == h.sizes.size && h.sizes.all { it in 1..MAX_TILE_BYTES })
            if (h.hashes.isNotEmpty()) require(h.key?.matches(countryPattern) == true && h.edition?.matches(datePattern) == true &&
                h.hashes.size == keys.size && h.hashes.all { digestPattern.matches(it) })
            else require(h.key == null && h.edition == null)
            OfflinePackHead(plan, h.sizes, bytes.size, h.hashes, h.key, h.edition)
        }.getOrNull()
    }
}

/** Reads [length] bytes of a country file from [from]. */
internal fun interface OfflinePackReader {
    suspend fun read(key: String, from: Long, length: Int): TileFetchResult
}

/** Verified, tile-aligned Range reads to the one approved public GCS bucket. */
internal class KtorOfflinePackReader(
    private val client: HttpClient, private val catalogue: OfflineCountryCatalogue,
) : OfflinePackReader {
    private val mutex = Mutex()
    private var activeHeader: Pair<String, Pair<ByteArray, OfflinePackHead>>? = null
    private var denied: Int? = null

    override suspend fun read(key: String, from: Long, length: Int): TileFetchResult = mutex.withLock {
        denied?.let { return@withLock TileFetchResult.Denied(it) }
        if (!catalogue.isPinned || length !in 1..MAX_RANGE_BYTES || from < 0 || !key.matches(countryPattern)) {
            return@withLock deny(403)
        }
        val pack = catalogue.packs[key] ?: return@withLock deny(403)
        val total = checkNotNull(pack.packBytes)
        if (from > total - length) return@withLock deny(403)
        val headPair = activeHeader?.takeIf { it.first == key }?.second ?: run {
            if (from != 0L || length != pack.headBytes) return@withLock deny(403)
            val result = fetch(key, 0, length, total)
            if (result !is TileFetchResult.Ok) return@withLock result
            val bytes = result.bytes
            val head = OfflinePackHead.decode(bytes)
            if (contentSha256Hex(bytes) != pack.headSha256 || head == null || head.key != key ||
                head.edition != catalogue.sourceEdition || head.hashes.size != head.sizes.size ||
                head.start(head.sizes.size) != total || !levelsMatch(pack, head)) return@withLock deny(403)
            (bytes to head).also { activeHeader = key to it }
        }
        val (header, head) = headPair
        if (from == 0L) return@withLock if (length == header.size) TileFetchResult.Ok(header.copyOf()) else deny(403)
        val first = head.sizes.indices.firstOrNull { head.start(it) == from } ?: return@withLock deny(403)
        val end = from + length
        val after = (first + 1..head.sizes.size).firstOrNull { head.start(it) == end } ?: return@withLock deny(403)
        val result = fetch(key, from, length, total)
        if (result !is TileFetchResult.Ok) return@withLock result
        for (i in first until after) {
            val tile = result.bytes.copyOfRange((head.start(i) - from).toInt(), (head.start(i + 1) - from).toInt())
            if (contentSha256Hex(tile) != head.hashes[i] || pngDimensions(tile) != (512 to 512)) return@withLock deny(403)
        }
        result
    }

    private fun levelsMatch(pack: OfflineCountryPack, head: OfflinePackHead): Boolean {
        val byZoom = head.plan.keys().withIndex().groupBy { it.value.z }
        return pack.levels.map { it.zoom }.toSet() == byZoom.keys && pack.levels.all { level ->
            val keys = byZoom.getValue(level.zoom)
            keys.size == level.tiles && keys.sumOf { head.sizes[it.index].toLong() } == level.bytes
        }
    }

    private fun deny(status: Int): TileFetchResult.Denied {
        denied = status
        activeHeader = null
        return TileFetchResult.Denied(status)
    }

    private suspend fun fetch(key: String, from: Long, length: Int, total: Long): TileFetchResult = try {
        val last = from + length - 1
        client.prepareGet("${catalogue.baseUrl}/$key.pack") {
            applyFunnelPrivacy()
            header(HttpHeaders.Range, "bytes=$from-$last")
        }.execute { response ->
            val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            when {
                response.status.value in listOf(401, 403, 429) || response.status.value in 300..399 ->
                    deny(response.status.value)
                // Never read a full object, even if a server ignores Range.
                response.status.value == 200 || response.status.value == 416 -> deny(403)
                response.status.value != 206 -> TileFetchResult.Transient
                response.headers[HttpHeaders.ContentRange] != "bytes $from-$last/$total" ||
                    declared != null && declared != length.toLong() -> deny(403)
                else -> {
                    val bytes = response.bodyAsChannel().readRemaining(length + 1L).readByteArray()
                    if (bytes.size == length) TileFetchResult.Ok(bytes) else deny(403)
                }
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        TileFetchResult.Transient
    }
}
