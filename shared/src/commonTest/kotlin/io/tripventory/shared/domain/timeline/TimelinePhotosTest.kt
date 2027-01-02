package io.tripventory.shared.domain.timeline

import io.tripventory.shared.domain.timeline.TimelineWorld.at
import io.tripventory.shared.domain.timeline.TimelineWorld.back
import io.tripventory.shared.domain.timeline.TimelineWorld.facts
import io.tripventory.shared.domain.timeline.TimelineWorld.home
import io.tripventory.shared.domain.timeline.TimelineWorld.routine
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelinePhotosTest {
    /** A small JPEG head with the given EXIF, in either byte order. */
    private fun head(little: Boolean, clock: String?, zone: String? = null, lat: Double? = null, lon: Double? = null, turn: Int = 1): ByteArray {
        val t = mutableListOf<Byte>()
        fun u16(v: Int) { val a = (v and 255).toByte(); val b = (v shr 8 and 255).toByte(); t += if (little) listOf(a, b) else listOf(b, a) }
        fun u32(v: Int) { if (little) { u16(v and 0xFFFF); u16(v ushr 16) } else { u16(v ushr 16); u16(v and 0xFFFF) } }
        fun put(at: Int, v: Int) { val keep = t.toList(); t.clear(); u32(v); val w = t.toList(); t.clear(); t += keep; w.forEachIndexed { i, b -> t[at + i] = b } }
        t += (if (little) "II" else "MM").encodeToByteArray().toList(); u16(42); u32(8)
        fun table(rows: List<Triple<Int, Int, Any>>): Map<Int, Int> {
            val later = mutableListOf<Pair<Int, Any>>(); val fields = mutableMapOf<Int, Int>()
            u16(rows.size)
            for ((tag, type, value) in rows) {
                u16(tag); u16(type); fields[tag] = t.size + 4
                when (value) {
                    is String -> { u32(value.length + 1); if (value.length < 4) { t += value.encodeToByteArray().toList(); repeat(4 - value.length) { t += 0 } } else { later += t.size to value; u32(0) } }
                    is List<*> -> { u32(3); later += t.size to value; u32(0) }
                    is Int -> { u32(1); if (type == 3) { u16(value); u16(0) } else u32(value) }
                }
            }
            u32(0)
            for ((at, value) in later) { put(at, t.size); if (value is String) { t += value.encodeToByteArray().toList(); t += 0 } else (value as List<*>).forEach { u32(((it as Double) * 1000).toInt()); u32(1000) } }
            return fields
        }
        val main = table(listOf(Triple(0x0112, 3, turn), Triple(0x8769, 4, 0), Triple(0x8825, 4, 0)))
        put(main.getValue(0x8769), t.size); table(listOfNotNull(clock?.let { Triple(0x9003, 2, it) }, zone?.let { Triple(0x9011, 2, it) }))
        put(main.getValue(0x8825), t.size)
        fun parts(v: Double) = kotlin.math.abs(v).let { a -> val d = a.toInt(); val m = ((a - d) * 60).toInt(); listOf(d.toDouble(), m.toDouble(), ((a - d) * 60 - m) * 60) }
        table(if (lat == null || lon == null) emptyList() else listOf(Triple(1, 2, if (lat < 0) "S" else "N"), Triple(2, 5, parts(lat)), Triple(3, 2, if (lon < 0) "W" else "E"), Triple(4, 5, parts(lon))))
        val size = t.size + 8
        return byteArrayOf(-1, 0xD8.toByte(), -1, 0xE1.toByte(), (size shr 8).toByte(), size.toByte()) + "Exif".encodeToByteArray() + byteArrayOf(0, 0) + t.toByteArray()
    }

    @Test fun clockZonePlaceAndTurnAreReadInBothByteOrders() {
        for (little in listOf(true, false)) {
            val f = TimelineExif.read(head(little, "2026:04:18 12:30:00", "+02:00", -33.8568, 151.2153, 6))
            assertEquals("2026-04-18", TimelineMoment(f.clock!!, 0).date.toString()); assertEquals(7200, f.offset); assertEquals(6, f.turn)
            assertEquals(-33.8568, f.lat!!, 1e-4); assertEquals(151.2153, f.lon!!, 1e-4)
        }
    }

    @Test fun missingWrongAndBrokenDataCountAsAbsent() {
        assertEquals(TimelinePhotoFacts(), TimelineExif.read(ByteArray(0))); assertEquals(TimelinePhotoFacts(), TimelineExif.read(ByteArray(400) { 7 }))
        assertNull(TimelineExif.read(head(true, "0000:00:00 00:00:00")).clock); assertNull(TimelineExif.read(head(true, "2026:02:31 12:00:00")).clock)
        assertNull(TimelineExif.read(head(true, null, "+2:00")).offset); assertNull(TimelineExif.read(head(true, null, lat = 0.0, lon = 0.0)).lat)
        val whole = head(false, "2026:04:18 12:30:00", "+02:00", 41.9, 12.5)
        for (n in whole.indices) TimelineExif.read(whole.copyOf(n))
    }

    @Test fun aPhotoIsProposedByItsTimeAndPlaceAndNeverPlacedByItself() = runTest {
        val facts = facts {
            routine()
            move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 12), 2600, 45.0, 15.0); move(at(3, 12, 16), 120, "FLYING", 45.3 to 15.3, home)
            move(at(5, 10, 8), 90, "FLYING", home, 45.3 to 25.3); visit(at(5, 10, 12), 2600, 45.0, 25.0); move(at(5, 12, 16), 120, "FLYING", 45.3 to 25.3, home); back()
        }
        val plan = TimelinePlanner.plan(facts)
        fun scene(id: String) = plan.scenes.first { it.place == id }.id
        fun clock(month: Int, day: Int, hour: Int) = at(month, day, hour) + 3600
        fun ask(p: TimelinePhotoFacts, shift: Int = 0) = TimelinePhotos.propose(facts, plan, p, shift)
        assertEquals(TimelinePhotoProposal(TimelinePhotoMatch.TIME, listOf(scene("g2"))), ask(TimelinePhotoFacts(clock(3, 11, 15))))
        assertEquals(TimelinePhotoProposal(TimelinePhotoMatch.PLACE, listOf(scene("g3"))), ask(TimelinePhotoFacts(lat = 45.01, lon = 25.01)))
        assertEquals(TimelinePhotoMatch.TIME_AND_PLACE, ask(TimelinePhotoFacts(clock(5, 11, 15), null, 45.01, 25.01)).match)
        assertEquals(TimelinePhotoProposal(TimelinePhotoMatch.CONFLICT, listOf(scene("g2"), scene("g3"))), ask(TimelinePhotoFacts(clock(3, 11, 15), null, 45.01, 25.01)))
        assertEquals(TimelinePhotoMatch.NONE, ask(TimelinePhotoFacts()).match); assertEquals(TimelinePhotoMatch.NONE, ask(TimelinePhotoFacts(clock(8, 1, 1))).match)
        // A clock that ran fifty hours behind is corrected for all photos at once.
        assertEquals(TimelinePhotoMatch.NONE, ask(TimelinePhotoFacts(clock(3, 7, 20))).match); assertEquals(TimelinePhotoMatch.TIME, ask(TimelinePhotoFacts(clock(3, 7, 20)), 26 * 60).match)

        fun with(edits: TimelineEdits) = TimelineFacts(facts.history, TimelineWorld, edits).let { TimelinePlanner.plan(it) }
        val photos = mapOf("photo-001" to TimelinePhotoPlace(scene("g2")), "photo-002" to TimelinePhotoPlace(scene("g3")))
        val pictured = with(TimelineEdits(photos = photos))
        assertEquals(setOf("photo-001", "photo-002"), pictured.photos.values.map { it.first }.toSet())
        assertFalse(pictured.revision == plan.revision); assertEquals(720, pictured.shots.last().end)
        // Hiding the place takes its photo with it, and bringing it back brings the photo.
        val hidden = with(TimelineEdits(photos = photos, hiddenCountries = setOf("BBB")))
        assertEquals(listOf("photo-002"), hidden.photos.values.map { it.first })
        for (length in TimelineLength.entries) assertTrue(with(TimelineEdits(length = length, photos = plan.scenes.mapIndexed { i, s -> "photo-$i" to TimelinePhotoPlace(s.id) }.toMap())).photos.size <= TimelinePlanner.photos(length))
        assertEquals(facts.countries.map { it.key }, TimelineFacts(facts.history, TimelineWorld, TimelineEdits(photos = photos)).countries.map { it.key })
    }
}
