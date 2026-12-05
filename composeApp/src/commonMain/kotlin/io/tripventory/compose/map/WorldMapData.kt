package io.tripventory.compose.map

import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull

/**
 * Simplified Natural Earth 1:110m world polygons loaded from the bundled binary resource
 * `files/map/world_110m.bin`. Geometry is used only for the offline country picker;
 * country classification and visited-country totals come from Tripventory's canonical catalogue.
 * Natural Earth data is public domain.
 */
internal data class WorldMapRing(val countryKey: String, val coordinates: FloatArray)

internal object WorldMapData {
    private const val RESOURCE_PATH = "files/map/world_110m.bin"
    private val PRIORITY_KEYS = setOf("NORTHERN_CYPRUS", "KOSOVO", "SOMALILAND")

    private var cachedRings: List<WorldMapRing>? = null
    private var cachedSelectableKeys: Set<String>? = null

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

    suspend fun ensureLoaded(): List<WorldMapRing> {
        cachedRings?.let { return it }
        val bytes = readBundledResourceBytes(RESOURCE_PATH)
        return cacheDecoded(decodeBinary(bytes))
    }

    fun countryAt(longitude: Double, latitude: Double): String? {
        if (longitude !in -180.0..180.0 || latitude !in -90.0..90.0) return null
        val loadedRings = rings
        // Smaller de-facto polygons overlap their internationally recognised parent polygon.
        // Test these first so a tap on Northern Cyprus/Kosovo/Somaliland does not resolve to the parent.
        return loadedRings.firstOrNull { it.countryKey in PRIORITY_KEYS && contains(it.coordinates, longitude, latitude) }?.countryKey
            ?: loadedRings.firstOrNull { contains(it.coordinates, longitude, latitude) }?.countryKey
    }

    internal fun decodeBinary(bytes: ByteArray): List<WorldMapRing> {
        require(bytes.size >= 6) { "World map binary resource is truncated (${bytes.size} bytes)" }
        require(
            bytes[0] == 'T'.code.toByte() &&
                bytes[1] == 'V'.code.toByte() &&
                bytes[2] == 'M'.code.toByte() &&
                bytes[3] == '1'.code.toByte()
        ) { "Invalid world map binary header" }

        var offset = 4
        val ringCount = readUInt16(bytes, offset)
        offset += 2

        val decoded = ArrayList<WorldMapRing>(ringCount)
        repeat(ringCount) {
            require(offset < bytes.size) { "Unexpected end of world map binary while reading key length" }
            val keyLength = bytes[offset].toInt() and 0xFF
            offset += 1
            require(offset + keyLength + 2 <= bytes.size) { "Unexpected end of world map binary while reading key" }
            val countryKey = bytes.decodeToString(offset, offset + keyLength)
            offset += keyLength

            val pairCount = readUInt16(bytes, offset)
            offset += 2
            val floatCount = pairCount * 2
            val byteCount = floatCount * 4
            require(offset + byteCount <= bytes.size) { "Unexpected end of world map binary while reading coordinates" }

            val coords = FloatArray(floatCount)
            for (i in 0 until floatCount) {
                coords[i] = Float.fromBits(readInt32(bytes, offset))
                offset += 4
            }
            decoded.add(WorldMapRing(countryKey, coords))
        }
        return decoded
    }

    private fun cacheDecoded(decoded: List<WorldMapRing>): List<WorldMapRing> {
        cachedRings = decoded
        cachedSelectableKeys = decoded.mapTo(linkedSetOf()) { it.countryKey }
        return decoded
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
