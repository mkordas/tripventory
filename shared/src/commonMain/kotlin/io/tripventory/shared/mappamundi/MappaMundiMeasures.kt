package io.tripventory.shared.mappamundi

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** Lifetime aggregates only. Source ids and individual intervals never leave the footprint reader. */
@Serializable
data class MappaMundiTotals(
    val episodes: Int,
    val visits: Int,
    val knownLengths: Int,
    val days: Int,
    val discoveries: Int,
    val firstYear: Int? = null,
    val continent: String? = null,
)

enum class MappaMeasure {
    VISITS, DAYS, DISCOVERIES;

    fun value(totals: MappaMundiTotals): Int = when (this) {
        VISITS -> totals.visits
        DAYS -> totals.days
        DISCOVERIES -> totals.discoveries
    }
}

fun offersDays(countries: Collection<MappaMundiTotals>): Boolean {
    val total = countries.sumOf { it.episodes.toLong() }
    return total > 0 && countries.sumOf { it.knownLengths.toLong() } * 10 >= total * 7
}

/** One source per counted country, as in JourneyPresence. A partial date proves a year, never a duration. */
data class MappaEpisode(val year: Int?, val start: LocalDate?, val through: LocalDate?)

fun mappaTotals(episodes: List<MappaEpisode>, discoveries: Int, continent: String?): MappaMundiTotals {
    // Union inclusive local days without materializing a day per visit or inferring the time between visits.
    val ranges = episodes.mapNotNull {
        val first = it.start?.toEpochDays()?.toLong() ?: return@mapNotNull null
        val last = it.through?.toEpochDays()?.toLong() ?: return@mapNotNull null
        if (last < first) null else first..last
    }.sortedBy { it.first }
    var days = 0
    var through = Long.MIN_VALUE
    for (range in ranges) {
        if (range.last <= through) continue
        days += (range.last - maxOf(range.first, through + 1) + 1).toInt()
        through = range.last
    }
    val years = episodes.mapNotNull { it.year }
    return MappaMundiTotals(episodes.size, years.size, ranges.size, days, discoveries, years.minOrNull(), continent)
}
