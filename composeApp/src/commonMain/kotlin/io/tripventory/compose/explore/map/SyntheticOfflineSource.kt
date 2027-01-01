package io.tripventory.compose.explore.map

import kotlin.math.floor
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A country file generated in memory: every tile that touches a box from level 3 to [maxZoom], and its middle down to street level if it has [cities]. */
internal class SyntheticPack(
    val key: String, west: Double, south: Double, east: Double, north: Double, maxZoom: Int = 7,
    cities: List<String> = emptyList(), tile: (TileKey) -> ByteArray,
) {
    val plan: TilePlan
    val file: ByteArray
    val entry: OfflineCountryPack

    init {
        plan = TilePlan((3..if (cities.isEmpty()) maxZoom else 13).flatMap { z ->
            val n = 1 shl z
            if (z > maxZoom) {
                val x = ((MapCameraState.lonToMercatorX((west + east) / 2)) * n).toInt()
                return@flatMap listOf(TileRun(z, ((MapCameraState.latToMercatorY((south + north) / 2)) * n).toInt(), x, x))
            }
            fun cell(value: Double) = floor(value * n).toInt().coerceIn(0, n - 1)
            val x0 = cell(MapCameraState.lonToMercatorX(west))
            val x1 = cell(MapCameraState.lonToMercatorX(east))
            (cell(MapCameraState.latToMercatorY(north))..cell(MapCameraState.latToMercatorY(south))).map { TileRun(z, it, x0, x1) }
        })
        val tiles = plan.keys().map(tile)
        val runs = plan.runs.joinToString(",") { "[${it.z},${it.y},${it.x0},${it.x1}]" }
        val json = """{"runs":[$runs],"sizes":[${tiles.joinToString(",") { it.size.toString() }}]}""".encodeToByteArray()
        val length = ByteArray(4) { (json.size ushr (24 - 8 * it)).toByte() }
        val head = "TVP1".encodeToByteArray() + length + json
        file = ByteArray(head.size + tiles.sumOf { it.size }).also { file ->
            head.copyInto(file)
            var at = head.size
            for (bytes in tiles) {
                bytes.copyInto(file, at)
                at += bytes.size
            }
        }
        val levels = plan.keys().zip(tiles).groupBy({ it.first.z }, { it.second.size.toLong() })
            .map { (zoom, sizes) -> OfflineCountryPack.Level(zoom, sizes.size, sizes.sum()) }
        entry = OfflineCountryPack(key, head.size, levels, cities.take(3), cities.size)
    }
}

internal const val SYNTHETIC_REGION_SOURCE = "tripventory-synthetic-regions"

/** Generated local maps for tests and browser evidence. The source has no URL and never uses the network. */
internal fun syntheticRegionSource(
    now: Instant, packs: List<SyntheticPack>, batchBytes: Int = 4_096,
    answer: suspend (key: String, from: Long, bytes: ByteArray) -> TileFetchResult = { _, _, bytes -> TileFetchResult.Ok(bytes) },
): OfflineTileSource = OfflineTileSource(
    id = SYNTHETIC_REGION_SOURCE,
    edition = "test-only",
    credits = listOf(TileCredit("Tripventory test tiles", "https://example.org/synthetic-tiles")),
    terms = OfflineRegionTerms.Permitted(
        reviewedAt = now - 1.days, expiresAt = now + 30.days, maxAge = 7.days,
        catalogue = OfflineCountryCatalogue("https://example.invalid/test-only", packs.associate { it.key to it.entry }),
        reader = { key, from, length ->
            answer(key, from, packs.first { it.key == key }.file.copyOfRange(from.toInt(), from.toInt() + length))
        },
        batchBytes = batchBytes,
    ),
)
