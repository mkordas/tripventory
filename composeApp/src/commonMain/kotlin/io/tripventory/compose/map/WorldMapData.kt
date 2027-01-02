package io.tripventory.compose.map

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.MissingResourceException
import kotlin.math.round

/**
 * Detailed Natural Earth 1:10m world territory outlines loaded from the bundled binary resource
 * `files/map/world_territories.bin` (`TVM2` per-ring quantized format).
 *
 * Covers all 249 ISO 3166-1 territories plus all 21 curated disputed, UK constituent and
 * ISO-Expanded territories (270 distinct territory keys). Geometry is used only for the
 * offline country picker; country classification and visited-country totals come from
 * Tripventory's canonical catalogue. Natural Earth data is public domain.
 */
internal data class WorldMapRing(
    val countryKey: String,
    val coordinates: FloatArray,
    val minLon: Float,
    val maxLon: Float,
    val minLat: Float,
    val maxLat: Float
) {
    val spanDegrees: Float
        get() = maxOf(maxLon - minLon, maxLat - minLat)
}

/**
 * The rings of one territory that a view of it should fit: the largest one, other large ones and those close by.
 * A far small island is still drawn, but must not shrink the mainland to a dot.
 */
internal fun framingRings(rings: List<WorldMapRing>): List<WorldMapRing> {
    fun area(ring: WorldMapRing) = (ring.maxLon - ring.minLon) * (ring.maxLat - ring.minLat)
    val main = rings.maxByOrNull(::area) ?: return emptyList()
    val reach = main.spanDegrees * 0.25f + 1f
    val centre = (main.minLon + main.maxLon) / 2f
    return rings.filter { ring ->
        val middle = (ring.minLon + ring.maxLon) / 2f
        val by = if (middle - centre > 180f) -360f else if (middle - centre < -180f) 360f else 0f
        area(ring) > area(main) * 0.15f || ring.minLon + by < main.maxLon + reach && ring.maxLon + by > main.minLon - reach &&
            ring.minLat < main.maxLat + reach && ring.maxLat > main.minLat - reach
    }
}

/**
 * A longitude interval may extend beyond +180°. Move a whole ring by a single
 * turn, never individual vertices: this preserves the original, unclamped shape.
 */
internal data class CountryFramingBounds(val west: Float, val east: Float, val south: Float, val north: Float) {
    fun longitudeShift(ring: WorldMapRing): Float {
        val frameCentre = (west + east) / 2f
        val ringCentre = (ring.minLon + ring.maxLon) / 2f
        return 360f * round((frameCentre - ringCentre) / 360f)
    }
}

internal fun countryFramingBounds(rings: List<WorldMapRing>): CountryFramingBounds? {
    val framed = framingRings(rings)
    if (framed.isEmpty()) return null
    val (west, east) = minimalMapLongitudeArc(framed.map { it.minLon.toDouble() to it.maxLon.toDouble() })
    return CountryFramingBounds(west.toFloat(), east.toFloat(), framed.minOf { it.minLat }, framed.maxOf { it.maxLat })
}

/** Retry one transient resource-loader miss; persistent missing assets and corrupt bytes still fail. */
internal suspend fun readWorldMapAsset(read: suspend () -> ByteArray): ByteArray = try {
    read()
} catch (_: MissingResourceException) {
    currentCoroutineContext().ensureActive()
    delay(150)
    read()
}

internal object WorldMapData {
    private const val RESOURCE_PATH = "files/map/world_territories.bin"
    private const val MICRO_TERRITORY_SPAN_DEGREES = 0.8f

    /**
     * Smaller disputed territories and sovereign enclaves that overlap or sit inside
     * a surrounding country polygon and must always win hit-tests and draw on top.
     */
    internal val PRIORITY_OVERLAY_KEYS: Set<String> = setOf(
        "NORTHERN_CYPRUS", "KOSOVO", "SOMALILAND", "ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA",
        "VAT", "SMR", "MCO", "GIB", "AND", "LIE", "LSO", "SWZ", "GMB", "BRN", "HKG", "MAC", "SGP", "PSE"
    )

    internal val UK_PARENT_KEY = "GBR"
    internal val UK_CONSTITUENT_KEYS: Set<String> = setOf(
        "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND"
    )

    internal val ISO_EXPANDED_PARENT_KEYS: Set<String> = setOf("BES", "GGY", "SHN", "SJM")
    internal val ISO_EXPANDED_KEYS: Set<String> = setOf(
        "BONAIRE", "SINT_EUSTATIUS", "SABA",
        "GUERNSEY_ISLAND", "ALDERNEY", "SARK",
        "SAINT_HELENA_ISLAND", "ASCENSION_ISLAND", "TRISTAN_DA_CUNHA",
        "SVALBARD", "JAN_MAYEN"
    )

    /** ISO Expanded groups by ISO code: the composite ISO entity's map key and the units it is split into. */
    internal val ISO_EXPANDED_GROUPS: Map<String, Pair<String, Set<String>>> = mapOf(
        "BQ" to ("BES" to setOf("BONAIRE", "SINT_EUSTATIUS", "SABA")),
        "GG" to ("GGY" to setOf("GUERNSEY_ISLAND", "ALDERNEY", "SARK")),
        "SH" to ("SHN" to setOf("SAINT_HELENA_ISLAND", "ASCENSION_ISLAND", "TRISTAN_DA_CUNHA")),
        "SJ" to ("SJM" to setOf("SVALBARD", "JAN_MAYEN"))
    )

    /** The ISO Expanded groups (`BQ`, `GG`, `SH`, `SJ`) switched on in [includedCategoryCodes] (`ISO_EXPANDED_BQ`, ...). */
    fun isoExpandedGroups(includedCategoryCodes: Set<String>): Set<String> =
        ISO_EXPANDED_GROUPS.keys.filterTo(hashSetOf()) { "ISO_EXPANDED_$it" in includedCategoryCodes }

    internal val OVERLAPPING_DISPUTED_KEYS: Set<String> = setOf(
        "NORTHERN_CYPRUS", "SOMALILAND", "ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA", "ESH"
    )

    internal val SUBUNIT_KEYS: Set<String> = UK_CONSTITUENT_KEYS + ISO_EXPANDED_KEYS

    private val loadMutex = Mutex()
    private var cachedRings: List<WorldMapRing>? = null
    private var cachedSelectableKeys: Set<String>? = null
    private var cachedMicroKeys: Set<String>? = null

    val isLoaded: Boolean
        get() = cachedRings != null

    val rings: List<WorldMapRing>
        get() {
            cachedRings?.let { return it }
            val syncBytes = readBundledResourceBytesSyncOrNull(RESOURCE_PATH) ?: return emptyList()
            return cacheDecoded(decodeBinary(syncBytes))
        }

    val selectableKeys: Set<String>
        get() {
            cachedSelectableKeys?.let { return it }
            val loaded = rings
            if (loaded.isEmpty()) return emptySet()
            return cachedSelectableKeys ?: loaded.mapTo(linkedSetOf()) { it.countryKey }.also {
                cachedSelectableKeys = it
            }
        }

    /** Small islands and micro-territories (< 0.8° across) that also receive tap-assist markers at 1× world zoom. */
    val microTerritoryKeys: Set<String>
        get() {
            cachedMicroKeys?.let { return it }
            val loaded = rings
            if (loaded.isEmpty()) return emptySet()
            return cachedMicroKeys ?: computeMicroKeys(loaded).also { cachedMicroKeys = it }
        }

    suspend fun ensureLoaded(): List<WorldMapRing> {
        cachedRings?.let { return it }
        return loadMutex.withLock {
            cachedRings ?: cacheDecoded(decodeBinary(readWorldMapAsset { readBundledResourceBytes(RESOURCE_PATH) }))
        }
    }

    /**
     * Determines whether a territory outline/marker should be shown for the user's current
     * counting switches:
     * - When `includeUkConstituents` is false (default), `GBR` is drawn as one unified country
     *   and England/Scotland/Wales/Northern Ireland are hidden; when true, the 4 constituent
     *   units are drawn separately and `GBR` is hidden.
     * - When `includeIsoExpanded` is false (default), composite ISO entities (`BES`, `GGY`,
     *   `SHN`, `SJM`) are drawn; when true, their expanded sub-units are drawn separately.
     * - When `includeDisputedOverlays` is false, overlapping disputed/breakaway overlays
     *   (`NORTHERN_CYPRUS`, `SOMALILAND`, `ABKHAZIA`, `SOUTH_OSSETIA`, `TRANSNISTRIA`,
     *   `ESH`) are hidden. Taps select an underlying independently sourced territory only
     *   where its geometry exists; missing or disputed ownership is not invented. Kosovo always remains
     *   separately selectable on the map.
     */
    fun isVisibleKey(
        key: String,
        includeUkConstituents: Boolean = false,
        includeIsoExpanded: Boolean = false,
        includeDisputedOverlays: Boolean = true,
        expandedGroups: Set<String> = emptySet()
    ): Boolean {
        if (includeUkConstituents) {
            if (key == UK_PARENT_KEY) return false
        } else {
            if (key in UK_CONSTITUENT_KEYS) return false
        }
        // `includeIsoExpanded` expands every group; otherwise only the listed groups are split into their units.
        for ((group, entry) in ISO_EXPANDED_GROUPS) {
            val expanded = includeIsoExpanded || group in expandedGroups
            if (key == entry.first && expanded) return false
            if (key in entry.second && !expanded) return false
        }
        if (!includeDisputedOverlays && key in OVERLAPPING_DISPUTED_KEYS) {
            return false
        }
        return true
    }

    fun visibleRings(
        includeUkConstituents: Boolean = false,
        includeIsoExpanded: Boolean = false,
        sourceRings: List<WorldMapRing> = rings,
        includeDisputedOverlays: Boolean = true,
        expandedGroups: Set<String> = emptySet()
    ): List<WorldMapRing> = sourceRings.filter {
        isVisibleKey(it.countryKey, includeUkConstituents, includeIsoExpanded, includeDisputedOverlays, expandedGroups)
    }

    /**
     * Returns all visible territory keys whose polygon contains `(longitude, latitude)`, ordered with
     * priority enclaves/disputed territories first, followed by standard entities and active sub-units.
     */
    fun countriesAt(
        longitude: Double,
        latitude: Double,
        includeUkConstituents: Boolean = false,
        includeIsoExpanded: Boolean = false,
        includeDisputedOverlays: Boolean = true,
        expandedGroups: Set<String> = emptySet()
    ): List<String> {
        if (longitude !in -180.0..180.0 || latitude !in -90.0..90.0) return emptyList()
        val loadedRings = rings
        val hits = linkedSetOf<String>()
        for (ring in loadedRings) {
            // Reject distant rings before evaluating the country-definition switches.
            if (longitude < ring.minLon || longitude > ring.maxLon || latitude < ring.minLat || latitude > ring.maxLat) {
                continue
            }
            if (!isVisibleKey(ring.countryKey, includeUkConstituents, includeIsoExpanded, includeDisputedOverlays, expandedGroups)) continue
            if (contains(ring.coordinates, longitude, latitude)) {
                hits.add(ring.countryKey)
            }
        }
        return hits.sortedBy { key ->
            when (key) {
                in PRIORITY_OVERLAY_KEYS -> 0
                in SUBUNIT_KEYS -> 1
                else -> 2
            }
        }
    }

    fun countryAt(
        longitude: Double,
        latitude: Double,
        includeUkConstituents: Boolean = false,
        includeIsoExpanded: Boolean = false,
        includeDisputedOverlays: Boolean = true,
        expandedGroups: Set<String> = emptySet()
    ): String? = countriesAt(
        longitude,
        latitude,
        includeUkConstituents,
        includeIsoExpanded,
        includeDisputedOverlays,
        expandedGroups
    ).firstOrNull()

    internal fun decodeBinary(bytes: ByteArray): List<WorldMapRing> {
        require(bytes.size >= 6) { "World map binary resource is truncated (${bytes.size} bytes)" }
        require(
            bytes[0] == 'T'.code.toByte() &&
                bytes[1] == 'V'.code.toByte() &&
                bytes[2] == 'M'.code.toByte() &&
                bytes[3] == '2'.code.toByte()
        ) { "Invalid world map binary header (expected TVM2)" }

        var offset = 4
        val ringCount = readUInt16(bytes, offset)
        offset += 2

        val decoded = ArrayList<WorldMapRing>(ringCount)
        repeat(ringCount) {
            require(offset < bytes.size) { "Unexpected end of world map binary while reading key length" }
            val keyLength = bytes[offset].toInt() and 0xFF
            offset += 1
            require(offset + keyLength + 18 <= bytes.size) { "Unexpected end of world map binary while reading ring header" }
            val countryKey = bytes.decodeToString(offset, offset + keyLength)
            offset += keyLength

            val minLon = Float.fromBits(readInt32(bytes, offset)); offset += 4
            val maxLon = Float.fromBits(readInt32(bytes, offset)); offset += 4
            val minLat = Float.fromBits(readInt32(bytes, offset)); offset += 4
            val maxLat = Float.fromBits(readInt32(bytes, offset)); offset += 4
            val vertexCount = readUInt16(bytes, offset); offset += 2

            val byteCount = vertexCount * 4
            require(offset + byteCount <= bytes.size) { "Unexpected end of world map binary while reading vertices" }

            val spanLon = maxLon - minLon
            val spanLat = maxLat - minLat
            val coords = FloatArray(vertexCount * 2)
            for (v in 0 until vertexCount) {
                val qx = readUInt16(bytes, offset); offset += 2
                val qy = readUInt16(bytes, offset); offset += 2
                coords[v * 2] = minLon + (qx / 65535f) * spanLon
                coords[v * 2 + 1] = minLat + (qy / 65535f) * spanLat
            }
            decoded.add(WorldMapRing(countryKey, coords, minLon, maxLon, minLat, maxLat))
        }
        return decoded
    }

    private fun cacheDecoded(decoded: List<WorldMapRing>): List<WorldMapRing> {
        cachedRings = decoded
        cachedSelectableKeys = decoded.mapTo(linkedSetOf()) { it.countryKey }
        cachedMicroKeys = computeMicroKeys(decoded)
        return decoded
    }

    private fun computeMicroKeys(decoded: List<WorldMapRing>): Set<String> {
        val maxSpanByKey = HashMap<String, Float>()
        for (ring in decoded) {
            val prev = maxSpanByKey[ring.countryKey] ?: 0f
            if (ring.spanDegrees > prev) maxSpanByKey[ring.countryKey] = ring.spanDegrees
        }
        return maxSpanByKey.filterValues { it < MICRO_TERRITORY_SPAN_DEGREES }.keys
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun readInt32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun contains(points: FloatArray, longitude: Double, latitude: Double): Boolean {
        var inside = false
        var j = points.size - 2
        var i = 0
        while (i < points.size) {
            val xi = points[i].toDouble()
            val yi = points[i + 1].toDouble()
            val xj = points[j].toDouble()
            val yj = points[j + 1].toDouble()
            val intersects = ((yi > latitude) != (yj > latitude)) &&
                (longitude < (xj - xi) * (latitude - yi) / ((yj - yi).takeIf { it != 0.0 } ?: 1e-12) + xi)
            if (intersects) inside = !inside
            j = i
            i += 2
        }
        return inside
    }
}
