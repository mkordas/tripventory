package io.tripventory.exchange

import io.tripventory.shared.api.StoryJourneyDraftDto
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** FIT local definitions determine field offsets, byte order and developer extensions.
 * Only record positions are candidates. Timestamps alone never establish a visit. */
internal fun readFit(bytes: ByteArray): List<StoryJourneyDraftDto> {
    val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun byte() = data.get().toInt() and 255
    val header = byte()
    require(header in 12..14 && bytes.copyOfRange(8,12).decodeToString() == ".FIT")
    val length = data.getInt(4)
    require(length > 0 && length == bytes.size - header - 2)
    var crc = 0
    for (b in bytes) {
        crc = crc xor (b.toInt() and 255)
        repeat(8) { crc = if (crc and 1 == 1) (crc ushr 1) xor 0xa001 else crc ushr 1 }
    }
    require(crc == 0)
    data.position(header)
    data.limit(header + length)
    data class Definition(val order: ByteOrder, val message: Int, val fields: List<Pair<Int,Int>>)
    val definitions = mutableMapOf<Int,Definition>()
    val points = mutableListOf<Pair<Double,Double>>()
    while (data.hasRemaining()) {
        val tag = byte()
        val compressed = tag and 128 != 0
        val local = if (compressed) (tag shr 5) and 3 else tag and 15
        if (!compressed && tag and 64 != 0) {
            byte()
            val order = if (byte() == 0) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val message = data.order(order).short.toInt()
            fun fields(custom: Boolean) = List(byte()) {
                val id = byte()
                val size = byte()
                byte()
                require(size > 0)
                (if (custom) -1 else id) to size
            }
            definitions[local] = Definition(order,message,fields(false) + if (tag and 32 != 0) fields(true) else emptyList())
        } else {
            val def = definitions.getValue(local)
            data.order(def.order)
            var lat: Double? = null
            var lon: Double? = null
            for ((id,size) in def.fields) {
                if (compressed && id == 253) continue
                if (def.message == 20 && id in 0..1 && size == 4) {
                    val raw = data.int
                    if (raw != Int.MAX_VALUE) {
                        val value = raw * (180.0 / 2147483648.0)
                        if (id == 0) lat = value else lon = value
                    }
                } else data.position(data.position() + size)
            }
            if (lat != null && lon != null) {
                val point = lat to lon
                if (points.size == 2) points[1] = point else points.add(point)
            }
        }
    }
    return endpoints(points,"FIT")
}
