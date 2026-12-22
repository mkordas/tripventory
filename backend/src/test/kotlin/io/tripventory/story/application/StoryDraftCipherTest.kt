package io.tripventory.story.application

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import java.util.Base64
import javax.crypto.AEADBadTagException

class StoryDraftCipherTest {
    private fun keyBase64(): String = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 7).toByte() })

    @Test
    fun roundTripsWithDistinctIvsPerEncryption() {
        val cipher = StoryDraftCipher(keyBase64(), MockEnvironment())
        val first = cipher.encryptText("Synthetic secret story: W 1994 roku Siena i Asyż.")
        val second = cipher.encryptText("Synthetic secret story: W 1994 roku Siena i Asyż.")
        assertFalse(first.contentEquals(second), "GCM encryption must use a fresh random IV every call")
        assertEquals("Synthetic secret story: W 1994 roku Siena i Asyż.", cipher.decryptText(first))
        assertEquals("Synthetic secret story: W 1994 roku Siena i Asyż.", cipher.decryptText(second))
        val raw = byteArrayOf(0, 1, 2, 3, 4)
        assertArrayEquals(raw, cipher.decryptBytes(cipher.encryptBytes(raw)))
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val cipher = StoryDraftCipher(keyBase64(), MockEnvironment())
        val encrypted = cipher.encryptText("sensitive transcript")
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0xFF).toByte()
        assertThrows(AEADBadTagException::class.java) { cipher.decryptText(encrypted) }
    }

    @Test
    fun failsClosedInProdWhenKeyMissing() {
        val env = MockEnvironment().apply { setActiveProfiles("prod") }
        assertThrows(IllegalStateException::class.java) { StoryDraftCipher("", env) }
    }

    @Test
    fun rejectsInvalidKeyLength() {
        val shortKey = Base64.getEncoder().encodeToString(ByteArray(16))
        assertThrows(IllegalArgumentException::class.java) { StoryDraftCipher(shortKey, MockEnvironment()) }
    }
}
