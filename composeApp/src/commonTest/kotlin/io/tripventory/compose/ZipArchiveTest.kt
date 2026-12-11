package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ZipArchiveTest {
    @Test
    fun crc32MatchesKnownVector() {
        assertEquals(0xCBF43926.toInt(), ZipArchive.crc32("123456789".encodeToByteArray()))
    }

    @Test
    fun duplicateNamesGetSuffix() {
        assertEquals(listOf("a.png", "a-2.png", "a-3.png", "b"), ZipArchive.uniqueNames(listOf("a.png", "a.png", "a.png", "b")))
    }

    @Test
    fun archiveHasLocalHeadersCentralDirectoryAndEnd() {
        val a = byteArrayOf(1, 2, 3)
        val zip = ZipArchive.build(listOf(BinaryFile("a.png", a), BinaryFile("b.png", ByteArray(0))))
        fun u32(o: Int) = (zip[o].toInt() and 0xFF) or ((zip[o + 1].toInt() and 0xFF) shl 8) or ((zip[o + 2].toInt() and 0xFF) shl 16) or ((zip[o + 3].toInt() and 0xFF) shl 24)
        fun u16(o: Int) = (zip[o].toInt() and 0xFF) or ((zip[o + 1].toInt() and 0xFF) shl 8)
        assertEquals(0x04034b50, u32(0))
        assertContentEquals(a, zip.copyOfRange(30 + 5, 30 + 5 + 3))
        val end = zip.size - 22
        assertEquals(0x06054b50, u32(end))
        assertEquals(2, u16(end + 10))
        assertEquals(0x02014b50, u32(u32(end + 16)))
    }
}
