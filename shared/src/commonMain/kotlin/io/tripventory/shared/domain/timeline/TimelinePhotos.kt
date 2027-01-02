package io.tripventory.shared.domain.timeline

import kotlinx.datetime.LocalDate
import kotlin.math.abs

/** What a photo says about itself. It is read on the device from the first bytes of the file and never leaves it. */
data class TimelinePhotoFacts(
    /** Seconds since 1970 as shown on the camera's clock, without a zone. */
    val clock: Long? = null,
    /** Set only when the camera wrote its zone. */
    val offset: Int? = null,
    val lat: Double? = null, val lon: Double? = null, val turn: Int = 1,
)

/** The part of EXIF that a film needs: when, where and which way up. Anything odd is treated as absent. */
object TimelineExif {
    fun read(head: ByteArray): TimelinePhotoFacts = try { find(head) } catch (_: IndexOutOfBoundsException) { TimelinePhotoFacts() }

    private fun find(b: ByteArray): TimelinePhotoFacts {
        fun u8(i: Int) = b[i].toInt() and 255
        if (b.size < 12 || u8(0) != 0xFF || u8(1) != 0xD8) return TimelinePhotoFacts()
        var at = 2
        while (at + 10 < b.size && u8(at) == 0xFF) {
            val marker = u8(at + 1); val size = u8(at + 2) * 256 + u8(at + 3)
            if (marker == 0xE1 && b.decodeToString(at + 4, at + 8) == "Exif") return tiff(b.copyOfRange(at + 10, minOf(b.size, at + 2 + size)))
            if (marker == 0xDA || size < 2) break
            at += 2 + size
        }
        return TimelinePhotoFacts()
    }

    private class Field(val type: Int, val count: Int, val at: Int)

    private fun tiff(t: ByteArray): TimelinePhotoFacts {
        val little = t[0] == 'I'.code.toByte()
        fun u16(i: Int): Int { val a = t[i].toInt() and 255; val c = t[i + 1].toInt() and 255; return if (little) a or (c shl 8) else (a shl 8) or c }
        fun u32(i: Int): Int = if (little) u16(i) or (u16(i + 2) shl 16) else (u16(i) shl 16) or u16(i + 2)
        fun table(at: Int): Map<Int, Field> = (0 until u16(at).coerceAtMost(200)).associate { n ->
            val e = at + 2 + n * 12; val type = u16(e + 2); val count = u32(e + 4)
            val bytes = count.toLong() * when (type) { 3 -> 2; 4, 9 -> 4; 5, 10 -> 8; else -> 1 }
            u16(e) to Field(type, count, if (bytes in 0..4) e + 8 else u32(e + 8))
        }
        fun Map<Int, Field>.text(tag: Int) = this[tag]?.takeIf { it.type == 2 && it.count in 1..64 }?.let { t.decodeToString(it.at, it.at + it.count).trimEnd('\u0000', ' ') }
        fun Map<Int, Field>.angle(tag: Int, sign: Int, negative: String): Double? {
            val f = this[tag]?.takeIf { it.type == 5 && it.count == 3 } ?: return null
            val (d, m, s) = (0..2).map { i -> val under = u32(f.at + i * 8 + 4); if (under == 0) return null; u32(f.at + i * 8).toDouble() / under }
            return (d + m / 60 + s / 3600) * if (text(sign) == negative) -1 else 1
        }
        val main = table(u32(4))
        val exif = main[0x8769]?.let { table(u32(it.at)) }.orEmpty()
        val gps = main[0x8825]?.let { table(u32(it.at)) }.orEmpty()
        val clock = clock(exif.text(0x9003) ?: exif.text(0x9004))
        val lat = gps.angle(2, 1, "S"); val lon = gps.angle(4, 3, "W")
        val placed = lat != null && lon != null && abs(lat) <= 90 && abs(lon) <= 180 && !(lat == 0.0 && lon == 0.0)
        return TimelinePhotoFacts(clock, zone(exif.text(0x9011) ?: exif.text(0x9010)), lat.takeIf { placed }, lon.takeIf { placed }, main[0x0112]?.let { u16(it.at) }?.takeIf { it in 1..8 } ?: 1)
    }

    /** `2026:04:18 12:30:00`; zeros and impossible dates are no date. */
    private fun clock(text: String?): Long? {
        val n = text?.split(':', ' ')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size >= 6 } ?: return null
        if (n[0] !in 1990..2100 || n[3] !in 0..23 || n[4] !in 0..59 || n[5] !in 0..60) return null
        val day = try { LocalDate(n[0], n[1], n[2]) } catch (_: IllegalArgumentException) { return null }
        return day.toEpochDays() * TimelineMoment.DAY + n[3] * 3600 + n[4] * 60 + n[5]
    }
    private fun zone(text: String?): Int? {
        if (text == null || text.length != 6 || text[0] !in "+-") return null
        val h = text.substring(1, 3).toIntOrNull() ?: return null; val m = text.substring(4, 6).toIntOrNull() ?: return null
        return if (h > 14 || m > 59) null else (h * 60 + m) * 60 * if (text[0] == '-') -1 else 1
    }
}

enum class TimelinePhotoMatch { TIME_AND_PLACE, TIME, PLACE,
    /** The clock and the position lead to different scenes. */
    CONFLICT, NONE }

/** One or two scenes a photo may belong to. It is a proposal: nothing is placed, and no visit is made, until the person says so. */
data class TimelinePhotoProposal(val match: TimelinePhotoMatch, val scenes: List<String>)

object TimelinePhotos {
    const val MOST = 20
    private const val NEAR = 60_000.0

    /** [shiftMinutes] corrects a camera whose clock ran wrong. */
    fun propose(facts: TimelineFacts, plan: TimelinePlan, photo: TimelinePhotoFacts, shiftMinutes: Int = 0): TimelinePhotoProposal {
        val clock = photo.clock?.plus(shiftMinutes * 60L)
        fun local(at: TimelineMoment): Long = at.epoch + (at.offset ?: photo.offset ?: 0)
        // The moment of a scene is the moment of its proof, compared on the local clock that the camera shows as well.
        val byTime = clock?.let { c ->
            plan.scenes.mapNotNull { scene ->
                scene.proof.mapNotNull { id -> facts.history.stay(id)?.let { it.start to it.end } ?: facts.history.legById[id]?.let { it.start to it.end } }
                    .minOfOrNull { (a, b) -> maxOf(local(a) - c, c - local(b), 0L) }?.let { scene to it }
            }.filter { it.second <= TimelineMoment.DAY * 2 }.minWithOrNull(compareBy({ it.second }, { it.first.at }))?.first
        }
        val lat = photo.lat; val lon = photo.lon
        val byPlace = if (lat == null || lon == null) null else plan.scenes.mapNotNull { s -> s.points.minOfOrNull { (a, b) -> TimelineGeo.meters(a, b, lat, lon) }?.let { s to it } }
            .filter { it.second <= NEAR }.minWithOrNull(compareBy({ if (it.first.id == byTime?.id) 0 else 1 }, { it.second }, { it.first.at }))?.first
        return when {
            byTime != null && byTime.id == byPlace?.id -> TimelinePhotoProposal(TimelinePhotoMatch.TIME_AND_PLACE, listOf(byTime.id))
            byTime != null && lat != null && byTime.points.isNotEmpty() -> TimelinePhotoProposal(TimelinePhotoMatch.CONFLICT, listOfNotNull(byTime.id, byPlace?.id))
            byTime != null -> TimelinePhotoProposal(TimelinePhotoMatch.TIME, listOf(byTime.id))
            byPlace != null -> TimelinePhotoProposal(TimelinePhotoMatch.PLACE, listOf(byPlace.id))
            else -> TimelinePhotoProposal(TimelinePhotoMatch.NONE, emptyList())
        }
    }
}
