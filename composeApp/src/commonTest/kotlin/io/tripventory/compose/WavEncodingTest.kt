package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals

class WavEncodingTest {
    @Test
    fun headerDescribes16kHzMono16BitPcm() {
        val wav = WavEncoding.pcm16MonoWav(byteArrayOf(1, 2, 3, 4))
        assertEquals(48, wav.size)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVEfmt ", wav.decodeToString(8, 16))
        assertEquals("data", wav.decodeToString(36, 40))
        assertEquals(40, wav[4].toInt()) // 36 + 4 data bytes
        assertEquals(1, wav[20].toInt()) // PCM
        assertEquals(1, wav[22].toInt()) // mono
        assertEquals(0x80, wav[24].toInt() and 0xff) // 16000 = 0x3E80
        assertEquals(0x3E, wav[25].toInt())
        assertEquals(16, wav[34].toInt())
        assertEquals(4, wav[40].toInt())
        assertEquals(listOf<Byte>(1, 2, 3, 4), wav.drop(44))
    }

    @Test
    fun emptyAudioStillHasHeader() {
        assertEquals(44, WavEncoding.pcm16MonoWav(ByteArray(0)).size)
    }
}
