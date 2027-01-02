package io.tripventory.deals

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class Scan(val slot: String, val path: String, val params: Map<String,String>) {
    val url get() = "https://api.api.sh/$path?" + params.entries.joinToString("&") { "${it.key}=${it.value}" }
}

/** Absolute slots do not repeat or skip work at Warsaw DST changes. Never replay a backlog. */
fun discovery(at: Instant, kiwiReplacement: Boolean = false): List<Scan> = buildList {
    val hour = at.truncatedTo(ChronoUnit.HOURS).epochSecond / 3600
    val date = at.atZone(ZoneId.of("Europe/Warsaw")).toLocalDate()
    val origin = if (hour % 2 == 0L) "KRK" else "KTW"
    val market = mapOf("market" to "PL", "currency" to "PLN")
    if (kiwiReplacement && hour % 4 < 2) {
        val start = date.plusDays((hour / 4 % 13) * 28)
        add(Scan("primary-$hour", "kiwi/v1/deals", market + mapOf(
            "from" to origin, "date" to start.toString(), "date_end" to minOf(start.plusDays(27), date.plusDays(365)).toString()
        )))
    } else {
        val params = market + mapOf("origin" to origin, "adults" to "1", "cabin" to "economy")
        val cursor = hour / 4 % 24
        val month = YearMonth.from(date).plusMonths(cursor / 2)
        val dates = if (hour % 4 < 2) emptyMap() else mapOf(
            "month" to month.toString(), "return_month" to month.plusMonths(cursor % 2).toString()
        )
        add(Scan("primary-$hour", "skyscanner/v1/everywhere", params + dates))
    }
    if (hour % 6 == 0L) {
        add(Scan("explore-$hour", "google-flights/v1/deals", mapOf(
            "from" to if (hour % 12 == 0L) "KRK" else "KTW", "currency" to "PLN", "gl" to "pl", "hl" to "pl"
        )))
    }
}
