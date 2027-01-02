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
    val arrivalSecond: Long? = null, val departureSecond: Long? = null,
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

/** Use a single clock for ranking and allowance allocation. Never round a 24h stay up to 25h. */
private fun List<DataRequest>.timed(firstSecond: Long): List<DataRequest> {
    var cursor = firstSecond
    return map { request ->
        val start = request.arrivalSecond ?: request.startHour?.times(3600L)
            ?: request.localDay?.let { it.toEpochDays() * 86400L } ?: cursor
        val end = request.departureSecond ?: request.endHour?.times(3600L) ?: (start + request.days * 86400L)
        cursor = end
        request.copy(startHour = start.floorDiv(3600L), endHour = (end + 3599L).floorDiv(3600L),
            arrivalSecond = start, departureSecond = end)
    }
}

/** Undated manual stops follow the preceding interval, always conditional on activation at the first stop. */
fun compareMobilePlans(
    requests: List<DataRequest>, offers: List<MobileOffer>, now: Long, hotspot: Boolean, fewest: Boolean,
): Selection {
    val stops = requests.timed(0L).map { request ->
        DataStop(request.key, requireNotNull(request.startHour), requireNotNull(request.endHour),
            request.gb * 1000, covered = request.covered, startSecond = requireNotNull(request.arrivalSecond),
            endSecond = requireNotNull(request.departureSecond))
    }
    return selectPlans(stops, offers.mapNotNull { it.asPlan(now) }, now, esim = true,
        requireHotspot = hotspot, preferInstallations = fewest)
}

/** Charge one balance in chronological order. Keep protected visits on the original time axis. */
fun RoamingRules.evaluateRoute(route: List<DataRequest>, template: Visit, today: LocalDate): List<DataRequest> {
    var balance = template.allowance?.remainingMb
    return route.timed(template.day.toEpochDays() * 86400L).mapIndexed { index, request ->
        val day = request.localDay ?: LocalDate.fromEpochDays(requireNotNull(request.arrivalSecond).floorDiv(86400L).toInt())
        request.copy(localDay = day,
            covered = request.covered || (index == 0 && template.alreadyConnected) || request.key == template.line)
    }.sortedBy { it.arrivalSecond }.map { request ->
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
