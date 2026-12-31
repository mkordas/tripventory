package io.tripventory.aviation.pulse

import kotlinx.serialization.json.*
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64

internal fun pulsePayload(input: Map<String,String>): Map<String,String> {
    val labels = when (input["locale"]) {
        "pl" -> "Aktualizacja lotu|Bramka|Terminal|Samolot|Odlot|Przylot|Taśma bagażowa"
        "de" -> "Flugaktualisierung|Gate|Terminal|Flugzeug|Abflug|Ankunft|Gepäckband"
        "fr" -> "Mise à jour du vol|Porte|Terminal|Avion|Départ|Arrivée|Tapis à bagages"
        "it" -> "Aggiornamento volo|Gate|Terminal|Aereo|Partenza|Arrivo|Nastro bagagli"
        "es" -> "Actualización del vuelo|Puerta|Terminal|Avión|Salida|Llegada|Cinta de equipaje"
        "pt" -> "Atualização do voo|Porta|Terminal|Avião|Partida|Chegada|Tapete de bagagem"
        else -> "Flight update|Gate|Terminal|Aircraft|Departure|Arrival|Baggage belt"
    }.split('|')
    val index = listOf("UPDATE","GATE","TERMINAL","TAIL","DEPARTURE","ARRIVAL","BELT").indexOf(input["field"]).coerceAtLeast(0)
    val details = if (index == 0) "" else " · " + input["before"].orEmpty().let { if (it.isEmpty()) "" else "$it → " } +
        input["after"].orEmpty().ifEmpty { "—" }
    return input.filterKeys { it in setOf("device","flight","event","expires","urgent") } + ("body" to labels[index] + details)
}

internal fun signPulseToken(header: JsonObject, claims: JsonObject, pkcs8: String): String {
    val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pkcs8)))
    val encoder = Base64.getUrlEncoder().withoutPadding()
    val content = listOf(header, claims).joinToString(".") { encoder.encodeToString(it.toString().toByteArray()) }
    val signer = Signature.getInstance("SHA256withECDSAinP1363Format")
    signer.initSign(key)
    signer.update(content.toByteArray())
    return content + "." + encoder.encodeToString(signer.sign())
}

/** Fixed vendor destinations only. Never log response bodies, endpoint paths, JWTs or registration data. */
internal class PulseTransport(private val config: PulseConfig) {
    private val http by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build()
    }
    private fun request(uri: String) = HttpRequest.newBuilder(URI(uri)).timeout(Duration.ofSeconds(5))

    fun send(input: Map<String,String>): Int {
        val platform = input.getValue("platform")
        if (!config.supports(platform)) return 503
        val data = pulsePayload(input)
        val expiry = data.getValue("expires").toLong()
        val now = Instant.now()
        if (expiry <= now.toEpochMilli()) return 204
        val token = input.getValue("token")
        return try {
            val req = when (platform) {
                "ANDROID" -> {
                    val auth = http.send(request("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token")
                        .header("Metadata-Flavor","Google").GET().build(), HttpResponse.BodyHandlers.ofString())
                    if (auth.statusCode() != 200) return 503
                    val access = pulseJson.parseToJsonElement(auth.body()).jsonObject.getValue("access_token").jsonPrimitive.content
                    val body = buildJsonObject {
                        putJsonObject("message") {
                            put("token",token)
                            put("data",pulseJson.encodeToJsonElement(data))
                            putJsonObject("android") {
                                put("ttl", "${(expiry - now.toEpochMilli()) / 1000}s")
                                put("collapse_key",data.getValue("flight"))
                                put("priority",if (data["urgent"] == "true") "high" else "normal")
                            }
                        }
                    }
                    request("https://fcm.googleapis.com/v1/projects/${config.fcmProject}/messages:send")
                        .header("Authorization","Bearer $access").header("Content-Type","application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build()
                }
                "IOS" -> {
                    require(token.matches(Regex("[a-f0-9]{64,256}")))
                    val host = if (config.appleSandbox) "api.sandbox.push.apple.com" else "api.push.apple.com"
                    val auth = signPulseToken(buildJsonObject { put("alg","ES256"); put("kid",config.appleKeyId) },
                        buildJsonObject { put("iss",config.appleTeam); put("iat",now.epochSecond) }, config.applePkcs8)
                    val body = buildJsonObject {
                        putJsonObject("aps") {
                            putJsonObject("alert") { put("title","Tripventory"); put("body",data.getValue("body")) }
                            put("thread-id",data.getValue("flight"))
                        }
                        put("pulse",pulseJson.encodeToJsonElement(data))
                    }
                    request("https://$host/3/device/$token").header("authorization","bearer $auth")
                        .header("apns-topic",config.appleTopic).header("apns-push-type","alert")
                        .header("apns-collapse-id",data.getValue("flight")).header("apns-expiration",(expiry/1000).toString())
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build()
                }
                "WEB" -> webPulseRequest(config,token,data,now)
                else -> return 400
            }
            if (expiry <= System.currentTimeMillis()) return 204
            val response = http.send(req,HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() == 404 && (platform == "WEB" ||
                platform == "ANDROID" && response.body().contains("UNREGISTERED"))) 410 else response.statusCode()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            503
        } catch (_: Exception) { 503 }
    }
}
