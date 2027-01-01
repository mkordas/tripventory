package io.tripventory.shared.connect

import kotlinx.serialization.Serializable
import kotlinx.datetime.LocalDate

@Serializable
data class PlnEstimate(val minor: Long, val date: String, val provider: String, val until: Long)

/** Only approved, first-use, single-pool products. Deadlines are exclusive UTC epoch seconds. */
@Serializable
data class MobileOffer(
    val partner: String,
    val sku: String,
    val destinations: Set<String>,
    val url: String,
    val gb: Int?,
    val days: Int?,
    val hotspot: Boolean?,
    val priceMinor: Long?,
    val currency: String?,
    val decimals: Int?,
    val priceUntil: Long,
    val linkUntil: Long,
    val coverageUntil: Long,
    val availableUntil: Long,
    val repeatable: Boolean = false,
    val estimate: PlnEstimate? = null,
) {
    val id get() = "$partner/$sku"

    fun current(now: Long): MobileOffer? = when {
        now >= minOf(linkUntil, coverageUntil, availableUntil) -> null
        now >= priceUntil -> copy(priceMinor = null, currency = null, decimals = null, estimate = null)
        estimate != null && now >= estimate.until -> copy(estimate = null)
        else -> this
    }

    // Only the optional indicative conversion may vary between display and click.
    fun confirmedBy(rows: List<MobileOffer>, now: Long): Boolean {
        val match = rows.singleOrNull { it.id == id } ?: return false
        val displayed = copy(estimate = null)
        return displayed.current(now) == displayed && match.copy(estimate = null) == displayed
    }

    fun asPlan(now: Long): Plan? {
        val offer = current(now) ?: return null
        if (gb == null || days == null || gb !in 1..1000 || days !in 1..365) return null
        return Plan(id, destinations, gb * 1000, days * 24, offer.priceMinor, offer.currency ?: "XXX",
            priceUntil, coverageUntil, linkUntil, availableUntil, hotspot == true, approved = true, repeatable = repeatable, estimate = offer.estimate)
    }
}

data class DataRequest(val key: String, val days: Int, val gb: Int, val startHour: Long? = null, val covered: Boolean = false,
    val localDay: LocalDate? = null, val endHour: Long? = null,
) {
    init { require(key.isNotBlank() && days in 1..365 && gb in 1..1000) }
}

/** A destination link is an option to inspect, never an assignment or proof of enough data. */
fun Selection.destinationLinks(offers: List<MobileOffer>, now: Long, hotspot: Boolean): List<MobileOffer> {
    if (hotspot) return emptyList()
    val missing = gaps.map { it.key }.distinct()
    if (missing.isEmpty()) return emptyList()
    val eligible = offers.groupBy { it.id }.values.mapNotNull { it.singleOrNull()?.current(now) }
        .filter { it.gb == null && it.days == null && it.priceMinor == null && it.destinations.size == 1 }
        .sortedBy { it.id }.groupBy { it.destinations.single() }
    // One choice per partner and territory, even on a return visit.
    return missing.flatMap { key -> eligible[key].orEmpty().distinctBy { it.partner } }
}

/** Undated manual stops follow the preceding interval, always conditional on activation at the first stop. */
fun compareMobilePlans(
    requests: List<DataRequest>, offers: List<MobileOffer>, now: Long, hotspot: Boolean, fewest: Boolean,
): Selection {
    var offset = 0L
    val stops = requests.map { request ->
        val start = request.startHour ?: offset
        offset = request.endHour ?: (start + request.days * 24L)
        DataStop(request.key, start, offset, request.gb * 1000, covered = request.covered)
    }
    return selectPlans(stops, offers.mapNotNull { it.asPlan(now) }, now, esim = true,
        requireHotspot = hotspot, preferInstallations = fewest)
}

/** Charge one balance in chronological order. Keep protected visits on the original time axis. */
fun RoamingRules.evaluateRoute(route: List<DataRequest>, template: Visit, today: LocalDate): List<DataRequest> {
    var balance = template.allowance?.remainingMb
    var start = template.day.toEpochDays() * 24
    return route.mapIndexed { index, request ->
        val hour = request.startHour ?: request.localDay?.let { it.toEpochDays() * 24L } ?: start
        start = request.endHour ?: (hour + request.days * 24L)
        val day = request.localDay ?: LocalDate.fromEpochDays((hour / 24).toInt())
        request.copy(startHour = hour, localDay = day,
            covered = request.covered || (index == 0 && template.alreadyConnected) || request.key == template.line)
    }.sortedBy { it.startHour }.map { request ->
        if (request.covered) return@map request
        val visit = template.copy(destination = request.key, day = requireNotNull(request.localDay),
            plannedMb = request.gb * 1000L, allowance = template.allowance?.copy(remainingMb = balance))
        val status = forStay(visit, today, request.days)
        val included = status.verdict == Verdict.INCLUDED && (status.hasAllowance || !template.alternativesRequested)
        // A stop assigned to another plan (including a shortage or an expired stay)
        // must not consume this one shared allowance.
        if (included && status.hasAllowance) balance = balance?.let { it - request.gb * 1000L }
        request.copy(covered = included)
    }
}
