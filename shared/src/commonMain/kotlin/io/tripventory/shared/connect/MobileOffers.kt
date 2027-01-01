package io.tripventory.shared.connect

import kotlinx.serialization.Serializable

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
) {
    val id get() = "$partner/$sku"

    fun current(now: Long): MobileOffer? = when {
        now >= minOf(linkUntil, coverageUntil, availableUntil) -> null
        now >= priceUntil -> copy(priceMinor = null, currency = null, decimals = null)
        else -> this
    }

    fun asPlan(now: Long): Plan? {
        val offer = current(now) ?: return null
        if (gb == null || days == null || gb !in 1..1000 || days !in 1..365) return null
        return Plan(id, destinations, gb * 1000, days * 24, offer.priceMinor, offer.currency ?: "XXX",
            priceUntil, coverageUntil, linkUntil, availableUntil, hotspot == true, approved = true)
    }
}

data class DataRequest(val key: String, val days: Int, val gb: Int) {
    init { require(key.isNotBlank() && days in 1..365 && gb in 1..1000) }
}

/** Manual consecutive 24-hour intervals, always conditional on activation at the first stop. */
fun compareMobilePlans(
    requests: List<DataRequest>, offers: List<MobileOffer>, now: Long, hotspot: Boolean, fewest: Boolean,
): Selection {
    var offset = 0L
    val stops = requests.map { request ->
        val start = offset
        offset += request.days * 24L
        DataStop(request.key, start, offset, request.gb * 1000)
    }
    return selectPlans(stops, offers.mapNotNull { it.asPlan(now) }, now, esim = true,
        requireHotspot = hotspot, preferInstallations = fewest)
}
