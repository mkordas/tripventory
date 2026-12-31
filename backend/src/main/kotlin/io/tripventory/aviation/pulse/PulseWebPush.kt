package io.tripventory.aviation.pulse

import kotlinx.serialization.json.*
import java.math.BigInteger
import java.net.URI
import java.net.http.HttpRequest
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun webPulseRequest(config: PulseConfig, subscription: String, data: Map<String,String>, now: Instant): HttpRequest {
    val sub = pulseJson.parseToJsonElement(subscription).jsonObject
    val uri = URI(sub.getValue("endpoint").jsonPrimitive.content)
    require(uri.scheme == "https" && uri.port == -1 && uri.userInfo == null && uri.fragment == null &&
        uri.host in setOf("fcm.googleapis.com","updates.push.services.mozilla.com","web.push.apple.com"))
    val keys = sub.getValue("keys").jsonObject
    fun key(name: String) = Base64.getUrlDecoder().decode(keys.getValue(name).jsonPrimitive.content)
    val encrypted = encryptPulse(key("p256dh"),key("auth"),pulseJson.encodeToString(data).toByteArray())
    val jwt = signPulseToken(buildJsonObject { put("typ","JWT"); put("alg","ES256") }, buildJsonObject {
        put("aud","https://${uri.host}")
        put("exp",now.epochSecond + 3600)
        put("sub",config.vapidSubject)
    },config.vapidPkcs8)
    return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
        .header("Authorization","vapid t=$jwt, k=${config.vapidPublic}")
        .header("TTL",((data.getValue("expires").toLong()-now.toEpochMilli()) / 1000).toString())
        .header("Content-Encoding","aes128gcm").header("Content-Type","application/octet-stream")
        .POST(HttpRequest.BodyPublishers.ofByteArray(encrypted)).build()
}

/** RFC 8291 section 3 and RFC 8188 single final record. The sender key and salt are unique per delivery. */
internal fun encryptPulse(receiver: ByteArray, auth: ByteArray, message: ByteArray): ByteArray {
    require(receiver.size == 65 && receiver.first() == 4.toByte() && auth.size == 16 && message.size <= 3993)
    val sender = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val public = sender.public as ECPublicKey
    fun fixed(value: BigInteger) = (ByteArray(32) + value.toByteArray()).takeLast(32).toByteArray()
    val encoded = byteArrayOf(4) + fixed(public.w.affineX) + fixed(public.w.affineY)
    val point = ECPoint(BigInteger(1,receiver,1,32),BigInteger(1,receiver,33,32))
    val peer = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point,public.params))
    val agreement = KeyAgreement.getInstance("ECDH")
    agreement.init(sender.private)
    agreement.doPhase(peer,true)
    fun hmac(key: ByteArray, value: ByteArray) = Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(key,"HmacSHA256"))
    }.doFinal(value)
    val secret = hmac(auth,agreement.generateSecret())
    val input = hmac(secret,"WebPush: info\u0000".toByteArray() + receiver + encoded + byteArrayOf(1))
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val prk = hmac(salt,input)
    fun expand(name: String, size: Int) = hmac(prk,"Content-Encoding: $name\u0000\u0001".toByteArray()).copyOf(size)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(expand("aes128gcm",16),"AES"), GCMParameterSpec(128,expand("nonce",12)))
    return ByteBuffer.allocate(86).put(salt).putInt(4096).put(65.toByte()).put(encoded).array() +
        cipher.doFinal(message + byteArrayOf(2))
}
