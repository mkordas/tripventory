package io.tripventory.deals.infrastructure

import io.tripventory.deals.Scan
import io.tripventory.shared.deals.pilotOrigins
import kotlinx.serialization.json.*
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime

/** A lead never establishes a bookable itinerary, even if a calendar has a precise fare. */
data class FareHint(
    val destination: String, val minor: Long, val currency: String,
    val departure: LocalDate?, val returnDate: LocalDate?, val club: Boolean,
    val trip: String, val airport: Boolean, val carrier: String?, val stops: Int?,
    val semantics: String,
)

fun verification(origin: String, destination: String, day: LocalDate, wizz: Boolean): List<Scan> {
    require(origin in pilotOrigins && destination.matches(Regex("[A-Z]{3}")) && destination != origin)
    val common = mapOf("from" to origin, "to" to destination, "date_from" to day.toString(),
        "date_to" to day.toString(), "fresh" to "1")
    val key = "verify-$origin-$destination-$day"
    if (!wizz) return listOf(Scan("$key-fr", "ryanair/v1/fares", common + ("currency" to "PLN")))
    return listOf("regular","wdc").map { type ->
        Scan("$key-w6-$type", "wizzair/v1/fares", common + mapOf("price_type" to type, "adults" to "1"))
    }
}

private fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.child(key: String) = get(key) as? JsonObject
private fun String?.date() = this?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

internal class SchemaChanged : RuntimeException()

fun Scan.readHints(body: JsonObject): List<FareHint> {
    val origin = params["origin"] ?: params["from"] ?: return emptyList()
    val actual = body.child("from")?.field("code") ?: body.child("origin")?.field("code")
        ?: body.field("from") ?: body.field("origin")
    if (origin !in pilotOrigins || actual != null && actual != origin) return emptyList()
    val wizz = path == "wizzair/v1/fares"
    val calendar = wizz || path == "ryanair/v1/fares"
    if (wizz && (body.field("price_type") != params["price_type"] ||
            body.child("from")?.field("code") != params["from"] ||
            body.child("to")?.field("code") != params["to"] ||
            body.child("passengers")?.field("adults") != "1")) return emptyList()
    if (calendar && !wizz && (body.field("from") != params["from"] ||
            body.field("to") != params["to"])) return emptyList()
    val key = when {
        calendar -> "days"
        path == "google-flights/v1/deals" -> "deals"
        else -> "destinations"
    }
    return (body[key] as? JsonArray ?: throw SchemaChanged()).mapNotNull { item ->
        val row = item as? JsonObject ?: return@mapNotNull null
        val source = row.child("source")?.field("airport") ?: row.field("origin")
        if (source != null && source != origin) return@mapNotNull null
        if (path == "kiwi/v1/deals" && source == null) return@mapNotNull null
        if (calendar && row.field("date") != params["date_from"]) return@mapNotNull null
        if (calendar && !wizz && (row.field("sold_out") != "false" || row.field("unavailable") != "false")) {
            return@mapNotNull null
        }
        if (wizz && (row.field("city_group_airport") != "false" ||
                (row.field("flights")?.toIntOrNull() ?: 0) <= 0)) return@mapNotNull null
        val destination = when (path) {
            "skyscanner/v1/everywhere" -> row.field("code")
            "google-flights/v1/deals" -> row.field("destination_airport") ?: row.field("destination")
            "kiwi/v1/deals" -> row.child("destination")?.field("airport")
            else -> params["to"]
        } ?: return@mapNotNull null
        val price = row.child("price")
        val currency = price?.field("currency") ?: row.field("currency") ?: body.field("currency")
        if (currency !in setOf("PLN","GBP","USD","EUR")) return@mapNotNull null
        val amount = price?.field("amount") ?: row.field("price") ?: return@mapNotNull null
        if (!amount.matches(Regex("[0-9]{1,7}(\\.[0-9]{1,2})?"))) return@mapNotNull null
        val minor = amount.toBigDecimal().movePointRight(2).longValueExact()
        if (minor <= 0) return@mapNotNull null
        val iso = row.field("departure")
        val local = iso?.let {
            runCatching { OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.of("Europe/Warsaw")).toLocalDate() }
                .getOrNull() ?: runCatching { java.time.LocalDateTime.parse(it).toLocalDate() }.getOrNull()
        }
        val start = (row.field("date") ?: row.field("start_date")).date() ?: local
        val end = row.field("end_date").date()
        if (end != null && start != null && end < start || destination == origin) return@mapNotNull null
        val google = path == "google-flights/v1/deals"
        val country = path == "skyscanner/v1/everywhere"
        val airport = !country && (!google || row.field("destination_airport") != null) &&
            destination.matches(Regex("[A-Z]{3}"))
        val trip = when {
            google || "return_month" in params -> "RT"
            calendar || country || path == "kiwi/v1/deals" -> "OW"
            else -> "UNKNOWN"
        }
        FareHint(destination,minor,currency!!,start,end,params["price_type"] == "wdc",trip,airport,
            row.field("airline_code")?.takeIf { it.matches(Regex("[A-Z0-9]{2}")) },
            row.field("stops")?.toIntOrNull()?.takeIf { it in 0..12 },
            when { country -> "COUNTRY_MIN"; calendar -> "CALENDAR"; google -> "EXPLORE_RT"; else -> "OW_HINT" })
    }
}

/** Deliberately not a Spring bean. No authorization issuer or live trigger is installed. */
internal class ApiSh(private val budget: DealBudget, private val key: String) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
        .followRedirects(HttpClient.Redirect.NEVER).build()

    fun execute(scan: Scan, period: OffsetDateTime, maxCost: Int, balance: Int?, retrievalAllowed: Boolean): List<FareHint> {
        require(retrievalAllowed && key.isNotBlank())
        val uri = URI(scan.url)
        require(uri.host == "api.api.sh" && uri.rawAuthority == uri.host && uri.path in setOf(
            "/ryanair/v1/fares", "/wizzair/v1/fares", "/skyscanner/v1/everywhere",
            "/google-flights/v1/deals", "/kiwi/v1/deals"))
        val request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(40)).header("x-api-key", key).GET().build()
        if (!budget.reserve(period, scan.slot, maxCost, balance, scan)) throw NoReservation()
        val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
        val json = response.body().use { stream ->
            if (response.statusCode() != 200) throw ScanFailure(response.statusCode(),
                response.headers().firstValue("Retry-After").orElse("").toLongOrNull())
            val bytes = stream.readNBytes(2_000_001)
            check(bytes.size <= 2_000_000)
            Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        }
        val charged = json.field("credits_used")?.toIntOrNull() ?: error("Unknown charge")
        val header = response.headers().firstValue("x-credits-used").orElse("").toIntOrNull()
        check(header == charged)
        val remaining = response.headers().firstValue("x-credits-remaining").orElse("").toIntOrNull()
        budget.settle(scan.slot, charged,remaining)
        check(charged <= maxCost && remaining != null && remaining in 0..1000)
        return scan.readHints(json)
    }
}
