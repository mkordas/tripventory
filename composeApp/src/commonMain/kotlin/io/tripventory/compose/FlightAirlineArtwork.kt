package io.tripventory.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

internal const val AIRLINE_QUALITY_PACK = "files/catalogue/airline-brand-quality.tsv"
private val artworkSha = Regex("[0-9a-f]{40}")
private val outputHash = Regex("[0-9a-f]{64}")

internal data class AirlineQuality(val sha: String, val vectorHash: String?, val rasterHash: String?) {
    val vectorPath get() = "files/catalogue/airline-vectors/$sha.tsv"
    val rasterPath get() = "files/catalogue/airline-hd/$sha.png"
}

internal fun parseAirlineQuality(raw: String): Map<String, AirlineQuality> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "mark_sha\tvector_sha256\thd_sha256")
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 3 && artworkSha.matches(f[0]))
        fun hash(value: String) = value.takeIf { it.isNotEmpty() }?.also { require(outputHash.matches(it)) }
        AirlineQuality(f[0], hash(f[1]), hash(f[2]))
    }
    require(rows.map { it.sha }.distinct().size == rows.size)
    return rows.associateBy { it.sha }
}

/** Strict, flattened solid-fill SVG path subset; unsupported geometry stays in the raster fallback. */
internal fun parseAirlineVector(raw: String): ImageVector {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.size >= 3 && lines[0] == "width\theight\tx\ty")
    val bounds = lines[1].split('\t').map(String::toFloat)
    require(bounds.size == 4 && bounds.all { it.isFinite() && kotlin.math.abs(it) <= 100000f })
    val (width, height, x, y) = bounds
    require(width > 0 && height > 0 && lines[2] == "fill\tfill_rule\tpath" && lines.size > 3)
    val builder = ImageVector.Builder("AirlineMark", 30.dp, (30 * height / width).dp, width, height)
    builder.addGroup(translationX = -x, translationY = -y)
    lines.drop(3).forEach { line ->
        val f = line.split('\t')
        require(f.size == 3 && Regex("#[0-9a-f]{6}").matches(f[0]) &&
            f[1] in setOf("nonzero", "evenodd") && f[2].length in 1..32000)
        builder.addPath(
            pathData = PathParser().parsePathString(f[2]).toNodes(),
            pathFillType = if (f[1] == "evenodd") PathFillType.EvenOdd else PathFillType.NonZero,
            fill = SolidColor(Color(0xff000000L or f[0].removePrefix("#").toLong(16)))
        )
    }
    builder.clearGroup()
    return builder.build()
}

internal data class AirlineArtworkMetadata(
    val rasters: Map<String, AirlineRaster>,
    val ink: Map<String, AirlineInkBounds>,
    val tones: Map<String, AirlineMarkTone>,
    val quality: Map<String, AirlineQuality>,
    val epochs: Map<String, LocalDate>,
    val excludedSlugs: Set<String> = emptySet(),
    val badgeOverrides: Map<String, AirlineBadgeOverride> = emptyMap()
)

internal fun parseAirlineEpochs(raw: String): Map<String, LocalDate> {
    val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(lines.firstOrNull() == "slug\tfrom\tevidence")
    val rows = lines.drop(1).map { line ->
        val f = line.split('\t')
        require(f.size == 3 && Regex("[a-z0-9-]+").matches(f[0]) && f[2].startsWith("https://"))
        f[0] to requireNotNull(airlineDepartureDate(f[1]))
    }
    require(rows.map { it.first }.distinct().size == rows.size)
    return rows.toMap()
}

// Retain the identity and source archive for actual logged flights, but do not
// promote independent freight/private operators to passenger-airline artwork.
internal fun parseNonPassengerSlugs(raw: String): Set<String> {
    val rows = raw.lineSequence().filter { it.isNotBlank() }.toList()
    require(rows.all { Regex("[a-z0-9-]+").matches(it) } && rows.distinct().size == rows.size)
    return rows.toSet()
}

internal fun passengerArtworkEligible(identity: AirlineIdentity, excludedSlugs: Set<String>): Boolean =
    identity.slug !in excludedSlugs

internal fun reviewedAirlineRaster(
    metadata: AirlineArtworkMetadata, carrier: ResolvedFlightCarrier, date: LocalDate?
): AirlineRaster? {
    if (date == null) return null
    val candidates = carrier.identity?.let(::listOf) ?: carrier.sharedIdentities
    if (candidates.any { !passengerArtworkEligible(it, metadata.excludedSlugs) || metadata.epochs[it.slug]?.let { from -> date < from } == true }) return null
    return airlineRasterFor(metadata.rasters, carrier, date)
}

/** Atomic, retryable metadata cache: no repeated table parse per flight and no eager bitmap loading. */
internal object FlightAirlineArtwork {
    private val lock = Mutex()
    private var cached: AirlineArtworkMetadata? = null

    suspend fun load(): AirlineArtworkMetadata? = lock.withLock {
        cached?.let { return@withLock it }
        try {
            suspend fun read(path: String) = readBundledResourceBytes(path).decodeToString()
            val rasters = parseAirlineRasters(read(AIRLINE_RASTER_PACK))
            val ink = parseAirlineInkBounds(read(AIRLINE_INK_PACK))
            val tones = parseAirlineMarkTones(read(AIRLINE_TONE_PACK))
            val quality = parseAirlineQuality(read(AIRLINE_QUALITY_PACK))
            val epochs = parseAirlineEpochs(read("files/catalogue/airline-brand-epochs.tsv"))
            val keys = rasters.values.map { it.sha }.toSet()
            require(ink.keys == keys && tones.keys == keys && quality.keys == keys)
            val exclusions = parseNonPassengerSlugs(read("files/catalogue/airline-non-passenger-slugs.txt"))
            require(exclusions.all { it in rasters })
            val overrides = parseAirlineBadgeOverrides(read("files/catalogue/airline-badge-overrides.tsv"))
            require(overrides.keys.all { it in keys })
            AirlineArtworkMetadata(rasters, ink, tones, quality, epochs, exclusions, overrides).also { cached = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
