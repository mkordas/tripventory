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
    fun duplicateNamesAreDetectedCaseInsensitively() {
        assertEquals(listOf("A.png", "a-2.png"), ZipArchive.uniqueNames(listOf("A.png", "a.png")))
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
        val central = u32(end + 16)
        assertEquals(0x02014b50, u32(central))
        assertEquals(end - central, u32(end + 12))
        // Entry 1 (a.png): CRC and sizes in the local and central headers, name length; entry 2 starts right after entry 1's data.
        assertEquals(ZipArchive.crc32(a), u32(14)); assertEquals(3, u32(18)); assertEquals(3, u32(22)); assertEquals(5, u16(26))
        assertEquals(ZipArchive.crc32(a), u32(central + 16)); assertEquals(3, u32(central + 20)); assertEquals(3, u32(central + 24)); assertEquals(5, u16(central + 28))
        val second = central + 46 + 5
        assertEquals(0x02014b50, u32(second))
        assertEquals(35 + 3, u32(second + 42))
        assertEquals(0x04034b50, u32(38))
    }
}
