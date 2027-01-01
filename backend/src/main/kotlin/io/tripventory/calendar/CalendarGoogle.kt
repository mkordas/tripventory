package io.tripventory.calendar

import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.shared.deals.Busy
import kotlinx.serialization.json.*
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Instant

internal enum class Treatment { BLOCK, FLEXIBLE, IGNORE }
internal class CalendarFailure(val status: Int, val retryAfterSeconds: Long? = null) : RuntimeException("Calendar request failed")
internal class Authorization(val url: String, val stateHash: String, val verifier: String)

internal class CalendarGoogle(
    private val clientId: String,
    private val secret: String,
    private val redirect: String,
    private val endpoint: String = "https://www.googleapis.com",
    private val tokens: String = "https://oauth2.googleapis.com",
) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NEVER).build()

    init {
        require(clientId.isNotBlank() && secret.isNotBlank())
        val uri = URI(redirect)
        require(uri.scheme=="https" && uri.host!=null && uri.userInfo==null && uri.query==null && uri.fragment==null)
        require(endpoint=="https://www.googleapis.com" || endpoint.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+")))
        require(tokens=="https://oauth2.googleapis.com" || tokens==endpoint && tokens.startsWith("http://127.0.0.1:"))
    }

    private fun encode(s: String) = URLEncoder.encode(s,Charsets.UTF_8).replace("+","%20")
    private fun form(values: Map<String,String>) = values.entries.joinToString("&") { it.key+"="+encode(it.value) }

    fun begin(scopes: Set<String>): Authorization {
        require(FREE in scopes && ALLOWED.containsAll(scopes))
        val state = ConnectTokenCrypto.generateToken("")
        val verifier = ConnectTokenCrypto.generateToken("")
        val params = mapOf("client_id" to clientId,"redirect_uri" to redirect,"response_type" to "code",
            "access_type" to "offline","prompt" to "consent","include_granted_scopes" to "false",
            "state" to state,"code_challenge" to ConnectTokenCrypto.pkceS256Challenge(verifier),
            "code_challenge_method" to "S256","scope" to scopes.sorted().joinToString(" "))
        return Authorization("https://accounts.google.com/o/oauth2/v2/auth?"+form(params),
            ConnectTokenCrypto.sha256Hex(state),verifier)
    }

    private fun request(url: String, token: String? = null, body: String? = null): JsonObject {
        try {
            val builder = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(12))
            if (token!=null) builder.header("Authorization","Bearer $token")
            if (body!=null) builder.header("Content-Type",if (token==null) "application/x-www-form-urlencoded" else "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
            val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
            return response.body().use { input ->
                if (response.statusCode()!=200) throw CalendarFailure(response.statusCode(),
                    response.headers().firstValue("Retry-After").orElse(null)?.let(::retryAfter))
                val data = input.readNBytes(2_000_001)
                require(data.size<=2_000_000)
                Json.parseToJsonElement(data.decodeToString(throwOnInvalidSequence=true)).jsonObject
            }
        } catch (e: CalendarFailure) {
            throw e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CalendarFailure(503)
        } catch (_: Exception) {
            throw CalendarFailure(502)
        }
    }

    // A provider can supply a delta or an HTTP date. Round up so retry never precedes it.
    private fun retryAfter(raw: String): Long? {
        val value = raw.trim()
        if (value.all { it in '0'..'9' } && value.isNotEmpty())
            return value.toLongOrNull() ?: Long.MAX_VALUE
        return runCatching {
            val duration = Duration.between(java.time.Instant.now(),
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant())
            if (duration.isNegative) 0L else duration.seconds + if (duration.nano == 0) 0 else 1
        }.getOrNull()
    }

    private fun token(params: Map<String,String>) = request("$tokens/token",body=form(params +
        mapOf("client_id" to clientId,"client_secret" to secret)))

    /** JSON primitives can be numbers or booleans. Never use them as credentials or scopes.
     * Malformed successful replies must take the same bounded failure path as transport errors. */
    private fun tokenString(result: JsonObject, key: String): String? {
        val value = result[key] ?: return null
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw CalendarFailure(502)
    }

    fun exchange(code: String, verifier: String, scopes: Set<String>): String {
        val result = token(mapOf("code" to code,"code_verifier" to verifier,"redirect_uri" to redirect,
            "grant_type" to "authorization_code"))
        if (tokenString(result,"scope")?.split(" ")?.toSet()!=scopes) throw CalendarFailure(403)
        return tokenString(result,"refresh_token")?.takeIf { it.isNotBlank() } ?: throw CalendarFailure(401)
    }

    fun refresh(refresh: String, scopes: Set<String>): String {
        val result = token(mapOf("refresh_token" to refresh,"grant_type" to "refresh_token"))
        if ("scope" in result && tokenString(result,"scope")?.split(" ")?.toSet()!=scopes)
            throw CalendarFailure(403)
        return tokenString(result,"access_token")?.takeIf { it.isNotBlank() } ?: throw CalendarFailure(401)
    }

    fun calendars(access: String, scopes: Set<String>): Map<String,String> {
        require(LIST in scopes)
        val result = mutableMapOf<String,String>()
        var cursor: String? = null
        repeat(20) {
            val response = request("$endpoint/calendar/v3/users/me/calendarList?fields=nextPageToken,items(id,summary,accessRole)" +
                (cursor?.let { "&pageToken="+encode(it) } ?: ""),access)
            for (entry in response.getValue("items").jsonArray) {
                val item = entry.jsonObject
                if (SHARED in scopes || item["accessRole"]?.jsonPrimitive?.content=="owner")
                    result[item.getValue("id").jsonPrimitive.content] = item.getValue("summary").jsonPrimitive.content
            }
            cursor = response["nextPageToken"]?.jsonPrimitive?.contentOrNull ?: return result
        }
        throw CalendarFailure(502)
    }

    fun busy(access: String, selected: Map<String,Treatment>, from: Instant, to: Instant): List<Busy> {
        val active = selected.filterValues { it!=Treatment.IGNORE }
        require(active.size in 1..50 && from<to)
        val body = buildJsonObject {
            put("timeMin",from.toString())
            put("timeMax",to.toString())
            putJsonArray("items") { active.keys.forEach { id -> addJsonObject { put("id",id) } } }
        }
        val response = request("$endpoint/calendar/v3/freeBusy",access,body.toString())
        try {
            require(Instant.parse(response.getValue("timeMin").jsonPrimitive.content)<=from &&
                Instant.parse(response.getValue("timeMax").jsonPrimitive.content)>=to)
            val calendars = response.getValue("calendars").jsonObject
            return active.flatMap { (id,treatment) ->
                val row = calendars.getValue(id).jsonObject
                require(row["errors"]?.jsonArray.orEmpty().isEmpty())
                row.getValue("busy").jsonArray.map {
                    val span = it.jsonObject
                    Busy(Instant.parse(span.getValue("start").jsonPrimitive.content),
                        Instant.parse(span.getValue("end").jsonPrimitive.content),treatment==Treatment.FLEXIBLE)
                }
            }
        } catch (_: Exception) {
            throw CalendarFailure(502)
        }
    }

    companion object {
        const val FREE = "https://www.googleapis.com/auth/calendar.freebusy"
        const val LIST = "https://www.googleapis.com/auth/calendar.calendarlist.readonly"
        const val SHARED = "https://www.googleapis.com/auth/calendar.events.freebusy"
        private val ALLOWED = setOf(FREE,LIST,SHARED)
    }
}
