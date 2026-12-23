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
    fun rejectsWrongKeyTruncatedBlobTamperedIvAndMiddleByte() {
        val cipher = StoryDraftCipher(keyBase64(), MockEnvironment())
        val wrongKey = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 99).toByte() })
        val otherCipher = StoryDraftCipher(wrongKey, MockEnvironment())
        val encrypted = cipher.encryptBytes("Synthetic audio payload 12345".toByteArray(Charsets.UTF_8))

        assertThrows(AEADBadTagException::class.java) { otherCipher.decryptBytes(encrypted) }
        for (len in listOf(0, 1, 12, 27)) {
            assertThrows(IllegalArgumentException::class.java) { cipher.decryptBytes(ByteArray(len)) }
        }

        val badIv = encrypted.copyOf()
        badIv[0] = (badIv[0].toInt() xor 0x01).toByte()
        assertThrows(AEADBadTagException::class.java) { cipher.decryptBytes(badIv) }

        val badMiddle = encrypted.copyOf()
        val mid = badMiddle.size / 2
        badMiddle[mid] = (badMiddle[mid].toInt() xor 0x40).toByte()
        assertThrows(AEADBadTagException::class.java) { cipher.decryptBytes(badMiddle) }
    }

    @Test
    fun bindsAadAndHandlesUnicodeSeparatorsAndCasing() {
        val cipher = StoryDraftCipher(keyBase64(), MockEnvironment())
        val aadA = "user-1|draft-A|0|audio".toByteArray(Charsets.UTF_8)
        val aadB = "user-1|draft-B|0|audio".toByteArray(Charsets.UTF_8)
        val aadCase = "USER-1|draft-A|0|AUDIO".toByteArray(Charsets.UTF_8)
        val payload = "SYNTH|Łódź/東京/✈️\u0000Café: e\u0301; ABC-123"

        val blob = cipher.encryptText(payload, aadA)
        assertEquals(payload, cipher.decryptText(blob, aadA))
        assertThrows(AEADBadTagException::class.java) { cipher.decryptText(blob, aadB) }
        assertThrows(AEADBadTagException::class.java) { cipher.decryptText(blob, aadCase) }
        assertThrows(AEADBadTagException::class.java) { cipher.decryptText(blob, null) }
    }

    @Test
    fun failsClosedInProdWhenKeyMissing() {
        for (profile in listOf("prod", "production", "prod-eu")) {
            val env = MockEnvironment().apply { setActiveProfiles(profile) }
            assertThrows(IllegalStateException::class.java) { StoryDraftCipher("", env) }
        }
    }

    @Test
    fun rejectsInvalidKeyLengthAndInvalidBase64() {
        val shortKey = Base64.getEncoder().encodeToString(ByteArray(16))
        assertThrows(IllegalArgumentException::class.java) { StoryDraftCipher(shortKey, MockEnvironment()) }
        assertThrows(IllegalArgumentException::class.java) { StoryDraftCipher("not-valid-base64!!!", MockEnvironment()) }
    }
}
