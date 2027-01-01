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
    val candidates = offers.mapNotNull { it.asPlan(now) }
    val best = selectPlans(stops, candidates, now, esim = true,
        requireHotspot = hotspot, preferInstallations = fewest)
    // Keep an actual choice on single-stop journeys even when both partners quote the same currency.
    // Reuse the solver's eligibility, ambiguity and hotspot checks. Never compare unrelated currencies.
    val winner = best.assignments.singleOrNull() ?: return best
    if (best.totalMinor == null || best.alternatives.isNotEmpty()) return best
    val unit = best.currency ?: return best
    if (candidates.singleOrNull { it.sku == winner }?.currency != unit) return best
    val choices = mutableListOf<Selection>()
    val remaining = candidates.groupBy { it.sku }.values.mapNotNull { it.singleOrNull() }
        .filter { it.currency == unit && it.minor != null && it.sku != winner }
        .toMutableList()
    repeat(2) {
        val next = selectPlans(stops, remaining, now, esim = true, requireHotspot = hotspot,
            preferInstallations = fewest)
        val sku = next.assignments.singleOrNull() ?: return best.copy(alternatives = choices)
        choices.add(next)
        remaining.removeAll { it.sku == sku }
    }
    return best.copy(alternatives = choices)
}

/** Charge one balance in chronological order. Keep protected visits on the original time axis. */
fun RoamingRules.evaluateRoute(route: List<DataRequest>, template: Visit, today: LocalDate): List<DataRequest> {
    var balance = template.allowance?.remainingMb
    var start = template.day.toEpochDays() * 24
    return route.mapIndexed { index, request ->
        val hour = request.startHour ?: start
        start = request.endHour ?: (hour + request.days * 24L)
        val day = request.localDay ?: LocalDate.fromEpochDays((hour / 24).toInt())
        request.copy(startHour = hour, localDay = day,
            covered = request.covered || (index == 0 && template.alreadyConnected) || request.key == template.line)
    }.sortedBy { it.startHour }.map { request ->
        if (request.covered) return@map request
        val visit = template.copy(destination = request.key, day = requireNotNull(request.localDay),
            plannedMb = request.gb * 1000L, allowance = template.allowance?.copy(remainingMb = balance))
        val status = forStay(visit, today, request.days)
        if (status.hasAllowance) balance = balance?.let { (it - request.gb * 1000L).coerceAtLeast(0L) }
        val included = status.verdict == Verdict.INCLUDED && (status.hasAllowance || !template.alternativesRequested)
        request.copy(covered = included)
    }
}
