package io.tripventory.compose.timelinefilm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Mp4HeaderTest {
    private val avcC = ByteArray(40) { it.toByte() }
    private fun ByteArray.int(at: Int) = (0..3).fold(0) { a, i -> a shl 8 or (this[at + i].toInt() and 255) }
    private fun ByteArray.name(at: Int) = decodeToString(at, at + 4)
    private fun ByteArray.find(name: String): Int = (0..size - 4).first { i -> name.indices.all { this[i + it].toInt() == name[it].code } }
    private fun ByteArray.has(name: String) = (0..size - 4).any { i -> name.indices.all { this[i + it].toInt() == name[it].code } }

    private fun samples(frames: Int) = List(frames) { Mp4Sample(1_000 + it % 7, it, it % 60 == 0) }

    @Test fun theIndexStandsBeforeThePicturesAndPointsAtTheFirstOne() {
        for (frames in listOf(720, 1800)) {
            val film = samples(frames); val head = Mp4Header.build(1080, 1920, 30, film, avcC, Mp4Colour.BT709)
            // ftyp, moov and the start of mdat, one right after the other.
            assertEquals("ftyp", head.name(4)); val moov = head.int(0)
            assertEquals("moov", head.name(moov + 4)); val mdat = moov + head.int(moov)
            assertEquals("mdat", head.name(mdat + 4)); assertEquals(mdat + 8, head.size)
            assertEquals(film.sumOf { it.size } + 8, head.int(mdat))
            assertEquals(head.size, head.int(head.find("stco") + 12))
            val sizes = head.find("stsz"); assertEquals(frames, head.int(sizes + 12)); assertEquals(1_001, head.int(sizes + 20))
            val times = head.find("stts"); assertEquals(1, head.int(times + 8)); assertEquals(frames, head.int(times + 12))
            // 720 and 1800 pictures last 24 and 60 seconds to the tick.
            val film0 = head.find("mvhd"); assertEquals(frames / 30 * head.int(film0 + 16), head.int(film0 + 20))
            assertEquals(frames / 60, head.int(head.find("stss") + 8))
            assertFalse(head.has("ctts")); assertFalse(head.has("edts"))
        }
    }

    @Test fun nothingAboutThePersonOrTheDeviceIsWritten() {
        val head = Mp4Header.build(1080, 1920, 30, samples(720), avcC, null)
        for (box in listOf("udta", "meta", "©xyz", "©day", "©nam", "soun", "uuid", "free")) assertFalse(head.has(box), box)
        // No time of making: both dates of the film and of its track are zero.
        for (box in listOf("mvhd", "tkhd", "mdhd")) assertEquals(listOf(0, 0), head.find(box).let { listOf(head.int(it + 8), head.int(it + 12)) }, box)
    }

    @Test fun picturesOutOfOrderKeepTheirTimes() {
        // I B B P: shown 0 3 1 2.
        val film = List(720) { i -> Mp4Sample(900, if (i == 0) 0 else (i - 1) / 3 * 3 + listOf(3, 1, 2)[(i - 1) % 3], i == 0) }.filter { it.shown < 720 }
        val head = Mp4Header.build(1080, 1920, 30, film, avcC, Mp4Colour.BT709)
        assertTrue(head.has("edts")); val shifts = head.find("ctts"); assertEquals(film.size, head.int(shifts + 8))
        val tick = head.int(head.find("mvhd") + 16) / 30
        val wait = head.int(head.find("elst") + 16)
        assertEquals(film.map { it.shown }, film.indices.map { i -> i + (head.int(shifts + 16 + 8 * i) - wait) / tick })
        assertTrue(film.indices.all { head.int(shifts + 16 + 8 * it) >= 0 })
    }

    @Test fun aFilmThatDoesNotBeginWithAWholePictureIsRefused() {
        assertFailsWith<IllegalArgumentException> { Mp4Header.build(1080, 1920, 30, listOf(Mp4Sample(10, 0, false)), avcC, null) }
        assertFailsWith<IllegalArgumentException> { Mp4Header.build(1080, 1920, 30, emptyList(), avcC, null) }
    }
}
