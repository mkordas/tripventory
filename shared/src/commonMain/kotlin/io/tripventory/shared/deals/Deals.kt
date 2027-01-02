package io.tripventory.shared.deals

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Instant

const val DEAL_RANK_VERSION = 3
val pilotOrigins = setOf("KRK", "KTW")

@Serializable
data class DealLeg(
    val from: String, val to: String, val carrier: String,
    val departure: String, val arrival: String, val fromZone: String, val toZone: String,
) {
    val start get() = Instant.parse(departure)
    val end get() = Instant.parse(arrival)
    val localStart get() = start.toLocalDateTime(TimeZone.of(fromZone))
    val localEnd get() = end.toLocalDateTime(TimeZone.of(toZone))
}

@Serializable
data class ClubEvidence(val source: String, val url: String, val checked: String, val generic: Boolean)

/** A checked price for one adult, economy including mandatory fees, in PLN grosz. */
@Serializable
data class Deal(
    val id: String, val outbound: List<DealLeg>, val inbound: List<DealLeg> = emptyList(),
    val regular: Long?, val club: Long? = null, val region: String, val country: String,
    val checked: String, val expires: String, val source: String,
    val charter: Boolean = false, val bagKg: Int? = null, val placeId: String? = null,
    val placeName: String? = null, val onwardKm: Int? = null, val selfTransfer: Boolean? = null,
    val bookingUrl: String? = null, val genericLink: Boolean = false,
    val destinationCity: String? = null,
    val countryId: String? = null, val island: Boolean? = null, val continent: String? = null,
    val clubEvidence: ClubEvidence? = null,
    val originZoneId: String? = null,
) {
    val origin get() = outbound.first().from
    val destination get() = outbound.last().to
    val roundTrip get() = inbound.isNotEmpty()
    val stops get() = outbound.lastIndex + inbound.lastIndex.coerceAtLeast(0)
    val savings get() = if (regular != null && club != null && club < regular) regular - club else null
    fun price(wdc: Boolean) = if (wdc && club != null) minOf(regular ?: club, club) else regular

    fun forMember(wdc: Boolean): Deal {
        val evidence = clubEvidence ?: return this
        if (!wdc || club == null || regular != null && regular <= club) return this
        return copy(source=evidence.source,bookingUrl=evidence.url,checked=evidence.checked,genericLink=evidence.generic)
    }

    fun eligible(now: Instant): Boolean = runCatching {
        val legs = outbound + inbound
        origin in pilotOrigins && origin != destination &&
            (!roundTrip || inbound.first().from == destination && inbound.last().to == origin) &&
            legs.all { it.from != it.to && it.start < it.end && it.localStart.year > 0 && it.localEnd.year > 0 } &&
            legs.zipWithNext().all { (a,b) -> a.to == b.from && a.end < b.start } &&
            outbound.first().start > now && Instant.parse(checked) <= now && now < Instant.parse(expires) &&
            listOfNotNull(regular, club).let { it.isNotEmpty() && it.all { p -> p in 1..100_000_000L } }
    }.getOrDefault(false)

    fun breakType(): Break? {
        if (!roundTrip) return null
        val go = outbound.first().localStart
        val back = inbound.last().localEnd
        val hours = (inbound.first().start - outbound.last().end).inWholeHours
        if (hours < 6) return null
        val days = go.date.daysUntil(back.date)
        return when {
            days == 0 -> Break.DAY
            back.date.dayOfWeek != DayOfWeek.SUNDAY -> null
            days == 1 || days == 2 && go.hour >= 17 -> Break.WEEKEND
            else -> null
        }
    }
}

enum class Break { DAY, WEEKEND }
enum class Segment { ALL, OW, RT, WEEKEND, DAY, CHARTER, SAVED }
enum class Order { MATCH, PRICE, DATE }

data class DealHistory(
    val countries: Set<String>? = null, val airports: Set<String>? = null,
    val places: Set<String>? = null, val wanted: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(), val saved: Set<String> = emptySet(),
)

@Serializable
data class DealFilter(
    val origins: Set<String> = pilotOrigins, val wdc: Boolean = false, val budget: Long? = null,
    val segment: Segment = Segment.ALL, val direct: Boolean = false, val bagKg: Int? = null,
    val month: String? = null, val carriers: Set<String> = emptySet(), val regions: Set<String> = emptySet(),
    val newCountry: Boolean = false, val newAirport: Boolean = false, val newPlace: Boolean = false,
    val order: Order = Order.MATCH,
    val minNights: Int? = null, val maxNights: Int? = null,
    val islandsOnly: Boolean = false, val continents: Set<String> = emptySet(),
    val startDate: String? = null, val endDate: String? = null,
    val connectionsOnly: Boolean = false,
    val wholeTrip: Boolean = false, val leave: Leave = Leave.ANY,
    val charterOnly: Boolean = false, val savedOnly: Boolean = false,
    val budgetCurrency: String? = null, val budgetMajor: Long? = null,
) {
    fun withBudget(amount: Long?, fx: DealFx) = copy(
        budget = amount?.let(fx::groszForBudget),
        budgetCurrency = amount?.let { fx.currency },
        budgetMajor = amount,
    )

    fun atRate(fx: DealFx): DealFilter {
        if (budgetMajor == null) return this
        // Never allow a stale conversion to increase a saved spending limit.
        return copy(budget = if (budgetCurrency == fx.currency) fx.groszForBudget(budgetMajor) else 0L)
    }

    fun select(rows: List<Deal>, now: Instant, history: DealHistory = DealHistory(),
               availability: AvailabilityIndex? = null, limits: Map<String,Limit> = emptyMap()): List<Deal> {
        val fits = mutableMapOf<String, Fit>()
        fun matchesTime(d: Deal): Boolean {
            if (availability == null && !wholeTrip) return leave == Leave.ANY
            val fit = availability?.evaluate(d)
            if (availability != null && fit == null || fit?.blocked == true) return false
            val maxLeave = availability?.profile?.schedule?.maxLeaveDays
            if (maxLeave != null && (fit?.workMinutes?.size ?: return false) > maxLeave) return false
            if (fit != null) fits[d.id] = fit
            if (wholeTrip) {
                if (!d.roundTrip || fit == null) return false
                val zone = DealZone(fit.zoneId)
                val first = zone.local(fit.trip.start).date.toString()
                val last = zone.local(Instant.fromEpochSeconds(fit.trip.end.epochSeconds,fit.trip.end.nanosecondsOfSecond.toLong()-1)).date.toString()
                if (startDate != null && first < startDate || endDate != null && last > endDate) return false
            }
            return when (leave) {
                Leave.ANY -> true
                Leave.NONE -> fit?.workMinutes?.isEmpty() == true
                Leave.ONE -> (fit?.workMinutes?.size ?: 2) <= 1
                Leave.FREE_WEEKEND -> fit?.freeWeekend == true
                Leave.LONG_WEEKEND -> fit?.longWeekend == true
            }
        }
        fun country(d: Deal) = history.countries?.contains(d.country) == false
        fun airport(d: Deal) = history.airports?.contains(d.destination) == false
        fun place(d: Deal) = d.placeId != null && history.places?.contains(d.placeId) == false
        fun saved(d: Deal) = d.id in history.saved
        fun score(d: Deal): Int {
            val cap = budget ?: limits[d.region]?.let { if (d.roundTrip) it.rt else it.ow } ?: 0L
            val price = d.price(wdc)!!
            return (if (price >= cap) 0 else ((cap - price) * 40 / cap).toInt()) +
                (if (country(d)) 20 else 0) + (if (place(d)) 15 else 0) + (if (airport(d)) 10 else 0) +
                (10 - 5 * d.stops).coerceAtLeast(0) + (if (d.placeId in history.wanted) 5 else 0) - (if (fits[d.id]?.flexible == true) 15 else 0)
        }
        val comparator = when (order) {
            Order.MATCH -> compareByDescending<Deal> { score(it) }
            Order.PRICE -> compareBy { it.price(wdc) }
            Order.DATE -> compareBy { it.outbound.first().start }
        }
        return rows.filter { d ->
            if (!d.eligible(now) || d.origin !in origins || d.id in history.hidden ||
                d.destination in history.hidden || d.country in history.hidden || d.placeId in history.hidden ||
                (d.price(wdc) ?: return@filter false) > (budget ?: Long.MAX_VALUE)) return@filter false
            val departure = d.outbound.first().localStart.date
            val nights = d.inbound.firstOrNull()?.let { d.outbound.last().localEnd.date.daysUntil(it.localStart.date) }
            matchesTime(d) && (!savedOnly || saved(d)) && (!charterOnly || d.charter) &&
                (startDate == null || departure.toString() >= startDate) &&
                (endDate == null || departure.toString() <= endDate) &&
                (!connectionsOnly || d.stops > 0) && (!islandsOnly || d.island == true) &&
                (continents.isEmpty() || d.continent in continents) &&
                (minNights == null || nights != null && nights >= minNights) &&
                (maxNights == null || nights != null && nights <= maxNights) &&
                (!direct || d.stops == 0) && (bagKg == null || (d.bagKg ?: -1) >= bagKg) &&
                (month == null || d.outbound.first().localStart.date.toString().startsWith(month)) &&
                (regions.isEmpty() || d.region in regions) &&
                (carriers.isEmpty() || (d.outbound + d.inbound).all { it.carrier in carriers }) &&
                (!newCountry || country(d)) && (!newAirport || airport(d)) && (!newPlace || place(d)) &&
                when (segment) {
                    Segment.ALL -> true
                    Segment.OW -> !d.roundTrip
                    Segment.RT -> d.roundTrip
                    Segment.DAY -> d.breakType() == Break.DAY
                    Segment.WEEKEND -> d.breakType() == Break.WEEKEND
                    Segment.CHARTER -> d.charter
                    Segment.SAVED -> saved(d)
                }
        }.distinctBy { it.id }.map { it.forMember(wdc) }.sortedWith(comparator.thenBy { it.price(wdc) }.thenBy { it.id })
    }
}

/** Only independently verified fares within the current policy can participate in selection. */
fun Deal.qualifyingFares(policy: RadarPolicy): Deal? {
    if (policy.paused || policy.observeOnly || source in policy.disabled) return null
    val limits = policy.limits[region] ?: return null
    val maximum = if (roundTrip) limits.rt else limits.ow
    val standard = regular?.takeIf { it in 1..maximum }
    val member = club?.takeIf { it in 1..maximum && (standard == null || it < standard) }
    if (standard == null && member == null) return null
    return copy(regular = standard, club = member, clubEvidence = clubEvidence.takeIf { member != null })
}

@Serializable
data class DealPage(val rows: List<Deal>, val status: String, val next: String? = null, val limits: Map<String,Limit> = emptyMap(), val calendarEnabled: Boolean = false)
