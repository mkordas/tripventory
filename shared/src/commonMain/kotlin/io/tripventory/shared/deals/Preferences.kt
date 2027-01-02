package io.tripventory.shared.deals

import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class DealPreferences(
    val version: Long = 0,
    val filter: DealFilter? = null,
    val compact: Boolean = false,
    val hidden: List<String> = emptyList(),
    val alerts: Boolean = false,
    val digest: Boolean = true,
    val quietStart: Int = 22,
    val quietEnd: Int = 7,
    val saved: Set<String> = emptySet(),
    val availability: Availability? = null,
    val calendarDismissed: Boolean = false,
) {
    fun valid(): Boolean {
        if (saved.size > 500 || saved.any { !it.matches(Regex("[a-zA-Z0-9_-]{1,64}")) } ||
            availability?.valid() == false) return false
        if (version !in 0..9_000_000_000L || quietStart !in 0..23 || quietEnd !in 0..23 ||
            hidden.size > 500 || hidden.distinct().size != hidden.size ||
            hidden.any { !it.matches(Regex("[A-Z]{2,3}|[0-9a-f-]{36}")) }) return false
        val f = filter ?: return true
        if (f.budgetMajor != null || f.budgetCurrency != null) {
            if (f.budgetMajor == null || f.budgetMajor !in 0..999999 || f.budget == null ||
                !io.tripventory.shared.countryprofile.SupportedFiatCurrencies.isSupported(f.budgetCurrency.orEmpty())) return false
        }
        return listOfNotNull(f.minNights,f.maxNights).all { it in 0..365 } &&
            (f.minNights ?: 0) <= (f.maxNights ?: 365) &&
            (!f.direct || !f.connectionsOnly) && f.continents.size <= 8 &&
            listOfNotNull(f.startDate,f.endDate).all { runCatching { kotlinx.datetime.LocalDate.parse(it) }.isSuccess } &&
            (f.startDate ?: "") <= (f.endDate ?: "9999-12-31") &&
            pilotOrigins.containsAll(f.origins) && (f.budget == null || f.budget in 0..99999900L) &&
            (f.bagKg == null || f.bagKg in 0..100) &&
            (f.month == null || f.month.matches(Regex("[0-9]{4}-(0[1-9]|1[0-2])"))) &&
            f.regions.size <= 12 && f.carriers.size <= 50 &&
            (f.regions + f.carriers + f.continents).all { it.matches(Regex("[A-Za-z0-9_ .-]{1,60}")) }
    }
}

data class NearbyBase(val airport: AirportSnapshotEntryDto, val km: Int)

/** Only positive passenger evidence. A coordinate alone never implies commercial service. */
fun nearbyBases(
    airports: List<AirportSnapshotEntryDto>, latitude: Double, longitude: Double, accuracyMeters: Double,
): List<NearbyBase> {
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || accuracyMeters !in 0.0..10000.0) return emptyList()
    val rad = PI / 180
    return airports.mapNotNull { airport ->
        val lat = airport.latitude ?: return@mapNotNull null
        val lon = airport.longitude ?: return@mapNotNull null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || airport.lifecycleStatus != "ACTIVE" ||
            airport.isVaulted || (airport.annualPassengers ?: 0) <= 0 ||
            !airport.iataCode.matches(Regex("[A-Z]{3}"))) return@mapNotNull null
        val a = sin((lat - latitude) * rad / 2).pow(2) +
            cos(latitude * rad) * cos(lat * rad) * sin((lon - longitude) * rad / 2).pow(2)
        NearbyBase(airport, (12742 * asin(sqrt(a.coerceIn(0.0,1.0)))).roundToInt())
    }.sortedBy { it.km }.distinctBy { it.airport.iataCode }
}

/** PLN is the comparison currency. Decimal text from the existing reference FX cache is scaled once. */
class DealFx private constructor(val currency: String, private val scaled: Long) {
    private val decimals = io.tripventory.shared.countryprofile.SupportedFiatCurrencies.decimalsOf(currency)
    private val scale = listOf(1L,10L,100L,1000L)[decimals]
    fun groszForBudget(major: Long): Long {
        require(major in 0..999999)
        return (major * 100_000_000L / scaled).coerceAtMost(99999900L)
    }
    fun format(grosz: Long, comma: Boolean): String {
        require(grosz in 0..100_000_000L)
        val whole = grosz / 100
        val partial = (grosz % 100) * scaled
        val total = whole * (scaled / 1_000_000L) * scale +
            (whole * (scaled % 1_000_000L) * scale + (partial * scale / 100) + 500000) / 1000000
        val fraction = if (decimals == 0) "" else (if (comma) "," else ".") +
            (total % scale).toString().padStart(decimals,'0')
        return "${total / scale}$fraction $currency"
    }
    companion object {
        val PLN = DealFx("PLN",1000000)
        fun from(code: String, decimal: String): DealFx? {
            if (!io.tripventory.shared.countryprofile.SupportedFiatCurrencies.isSupported(code) ||
                !decimal.matches(Regex("[0-9]{1,6}(\\.[0-9]{1,18})?"))) return null
            val units = decimal.substringBefore('.').toLong() * 1000000 +
                decimal.substringAfter('.', "").take(6).padEnd(6,'0').toLong()
            return if (units > 0) DealFx(code,units) else null
        }
    }
}
