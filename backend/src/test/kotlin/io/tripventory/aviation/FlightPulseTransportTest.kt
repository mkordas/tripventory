package io.tripventory.aviation

import io.tripventory.aviation.pulse.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Base64

class FlightPulseTransportTest {
    @Test
    fun redactionAndLocalization() {
        val gate = mapOf("field" to "GATE","before" to "A08","after" to "A24","locale" to "pl","token" to "SYNTH")
        assertEquals("Bramka · A08 → A24", pulsePayload(gate)["body"])
        listOf("en","pl","es","it","fr","de","pt").forEach { language ->
            val hidden = pulsePayload(gate + mapOf("field" to "UPDATE","locale" to language))
            assertEquals(setOf("body"), hidden.keys)
            assertFalse(hidden.toString().contains("A24"))
            assertFalse(hidden.toString().contains("SYNTH"))
        }
    }

    @Test
    fun encryptedWebPushHasSingleFinalRecordAndRejectsArbitraryDestinations() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val server = generator.generateKeyPair()
        val receiver = generator.generateKeyPair()
        val point = receiver.public.encoded.takeLast(65).toByteArray()
        val auth = ByteArray(16) { it.toByte() }
        val plain = "SYNTH".toByteArray()
        val encrypted = encryptPulse(point,auth,plain)
        assertEquals(86 + plain.size + 17, encrypted.size)
        assertEquals(4096, ByteBuffer.wrap(encrypted).getInt(16))
        assertEquals(65, encrypted[20].toInt())
        assertFalse(encrypted.contentEquals(encryptPulse(point,auth,plain)))
        val base = Base64.getUrlEncoder().withoutPadding()
        val config = PulseConfig().apply {
            vapidSubject = "mailto:test@example.invalid"
            vapidPkcs8 = Base64.getEncoder().encodeToString(server.private.encoded)
            vapidPublic = base.encodeToString(server.public.encoded.takeLast(65).toByteArray())
        }
        fun build(host: String) = webPulseRequest(config,
            """{"endpoint":"https://$host/push/SYNTH","keys":{"auth":"${base.encodeToString(auth)}","p256dh":"${base.encodeToString(point)}"}}""",
            mapOf("expires" to "125000"),Instant.EPOCH)
        assertThrows(IllegalArgumentException::class.java) { build("fcm.googleapis.com.example.invalid") }
        val request = build("fcm.googleapis.com")
        assertEquals("125",request.headers().firstValue("TTL").get())
        assertEquals("aes128gcm",request.headers().firstValue("Content-Encoding").get())
    }
}
