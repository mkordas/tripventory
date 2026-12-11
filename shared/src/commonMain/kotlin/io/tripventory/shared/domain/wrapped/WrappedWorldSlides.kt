package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.wrapped.WK.counted
import io.tripventory.shared.domain.wrapped.WK.fig
import io.tripventory.shared.domain.wrapped.WK.name
import io.tripventory.shared.domain.wrapped.WK.share
import kotlin.math.ln
import kotlin.math.roundToInt

/** Country, population and trophy slides (lifetime deck only: a country or trophy carries no acquisition date, Tier E). */
internal object WrappedWorldSlides {
    private const val KM_PER_DEGREE = 111.19
    private const val WORLD_POPULATION = 8_200_000_000.0

    fun countryTally(input: WrappedInput, year: Int?): WrappedSlide? {
        val visited = input.countries.size
        val total = input.countriesTotal
        if (year != null || total == null || visited == 0 || total < visited) return null
        val territories = input.countries.count { it.dependent }
        val lines = buildList {
            add(fig("wrapped.line.countries", WrappedValue.Progress(visited, total)))
            add(fig("wrapped.line.list_share", WrappedValue.Percent(share(visited, total))))
            if (total > visited) add(fig("wrapped.line.set_left", WrappedValue.Count((total - visited).toLong())))
            if (territories > 0) add(fig("wrapped.line.territories_visited", WrappedValue.Count(territories.toLong())))
        }
        return WrappedSlide(WrappedSlideKind.COUNTRY_TALLY, lines = lines)
    }

    fun countryExtremes(input: WrappedInput, year: Int?): WrappedSlide? {
        val located = input.countries.filter { it.latitude != null && it.longitude != null }
        if (year != null || located.size < 3) return null
        val reach = (located.maxOf { it.latitude!! } - located.minOf { it.latitude!! }) * KM_PER_DEGREE
        if (reach < 500) return null
        return WrappedSlide(
            WrappedSlideKind.COUNTRY_EXTREMES,
            lines = listOf(
                fig("wrapped.line.ns_reach", WrappedValue.Kilometres(reach.toLong())),
                name("wrapped.line.northernmost_country", located.maxWith(compareBy<WrappedCountry> { it.latitude!! }.thenByDescending { it.name }).name),
                name("wrapped.line.southernmost_country", located.minWith(compareBy<WrappedCountry> { it.latitude!! }.thenBy { it.name }).name),
                name("wrapped.line.easternmost_country", located.maxWith(compareBy<WrappedCountry> { it.longitude!! }.thenByDescending { it.name }).name),
                name("wrapped.line.westernmost_country", located.minWith(compareBy<WrappedCountry> { it.longitude!! }.thenBy { it.name }).name)
            )
        )
    }

    fun recentCountries(input: WrappedInput, year: Int?): WrappedSlide? {
        val dated = input.countries.filter { it.lastVisitedOn?.length == 10 }.sortedWith(compareByDescending<WrappedCountry> { it.lastVisitedOn }.thenBy { it.name })
        if (year != null || dated.size < 3) return null
        val lines = dated.take(4).mapIndexed { i, c ->
            val y = c.lastVisitedOn!!.take(4).toIntOrNull()
            val m = c.lastVisitedOn.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 }
            val notes = if (y != null && m != null) listOf(WrappedNote(WrappedValue.Month(m, y), WrappedLineKind.DATE)) else emptyList()
            name(if (i == 0) "wrapped.line.latest_country" else "wrapped.line.country_before", c.name, notes = notes)
        }
        return WrappedSlide(WrappedSlideKind.RECENT_COUNTRIES, lines = lines)
    }

    /** The least-visited countries the user has been to, by the catalogue's estimate of tourist arrivals (so only a rough guide). */
    fun rarestCountries(input: WrappedInput, year: Int?): WrappedSlide? {
        val known = input.countries.filter { (it.annualVisitors ?: 0) > 0 }.sortedWith(compareBy<WrappedCountry> { it.annualVisitors }.thenBy { it.name })
        if (year != null || known.size < 3) return null
        val top = known.take(5)
        val lo = ln(top.first().annualVisitors!!.toDouble())
        val hi = ln(top.last().annualVisitors!!.toDouble())
        val ranking = top.map { c ->
            val f = if (hi <= lo) 1f else (1.0 - 0.75 * (ln(c.annualVisitors!!.toDouble()) - lo) / (hi - lo)).toFloat()
            WrappedRank(c.name, null, c.annualVisitors!!, "wrapped.note.visitors", fraction = f)
        }
        return WrappedSlide(
            WrappedSlideKind.RAREST_COUNTRIES,
            lines = listOf(fig("wrapped.line.rarest_visitors", WrappedValue.Count(top.first().annualVisitors!!))), ranking = ranking
        )
    }

    fun populationReach(input: WrappedInput, year: Int?): WrappedSlide? {
        val known = input.countries.filter { (it.population ?: 0) > 0 }
        // Needs a figure for most visited countries, otherwise the total would be a guess.
        if (year != null || known.size < 3 || known.size * 10 < input.countries.size * 7) return null
        val sum = known.sumOf { it.population!! }
        val biggest = known.maxWith(compareBy<WrappedCountry> { it.population }.thenByDescending { it.name })
        val smallest = known.minWith(compareBy<WrappedCountry> { it.population }.thenBy { it.name })
        return WrappedSlide(
            WrappedSlideKind.POPULATION_REACH,
            lines = listOf(
                fig("wrapped.line.people_reach", WrappedValue.Decimal(sum / 1_000_000_000.0)),
                fig("wrapped.line.world_pop_share", WrappedValue.Percent((sum * 100.0 / WORLD_POPULATION).roundToInt().coerceAtMost(100))),
                name("wrapped.line.biggest_country_pop", biggest.name, notes = listOf(counted(biggest.population!!, "wrapped.note.people"))),
                name("wrapped.line.smallest_country_pop", smallest.name, notes = listOf(counted(smallest.population!!, "wrapped.note.people")))
            )
        )
    }

    fun trophyCabinet(input: WrappedInput, year: Int?): WrappedSlide? {
        val trophies = input.trophies
        val sets = input.setProgress.filter { it.total > 0 }
        if (year != null || trophies == null || trophies < 1 || sets.size < 3) return null
        val complete = sets.count { it.collected >= it.total }
        val started = sets.count { it.collected > 0 }
        val lines = buildList {
            add(fig("wrapped.line.trophies", WrappedValue.Count(trophies.toLong())))
            if (complete > 0) add(fig("wrapped.line.sets_complete", WrappedValue.Count(complete.toLong())))
            add(fig("wrapped.line.sets_started", WrappedValue.Count(started.toLong())))
            add(fig("wrapped.line.sets_tracked", WrappedValue.Count(sets.size.toLong())))
        }
        return WrappedSlide(WrappedSlideKind.TROPHY_CABINET, lines = lines)
    }

    fun closestSets(input: WrappedInput, year: Int?): WrappedSlide? {
        val open = input.setProgress.filter { it.total > 0 && it.collected in 1 until it.total }
            .sortedWith(compareByDescending<WrappedSetProgress> { it.collected * 1000L / it.total }.thenBy { it.familyId })
        if (year != null || open.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.CLOSEST_SETS,
            lines = listOf(fig("wrapped.line.sets_in_progress", WrappedValue.Count(open.size.toLong()))),
            ranking = open.take(5).map {
                val pct = share(it.collected, it.total)
                WrappedRank(null, null, pct.toLong(), "wrapped.note.percent_done", nameKey = "wrapped.set.${it.familyId}", fraction = pct / 100f)
            }
        )
    }

    fun explorerScore(input: WrappedInput, year: Int?): WrappedSlide? {
        val score = input.score
        if (year != null || score == null || score.total < 1) return null
        val lines = buildList {
            add(fig("wrapped.line.explorer_points", WrappedValue.Count(score.total.toLong())))
            if (score.places > 0) add(fig("wrapped.line.points_places", WrappedValue.Count(score.places.toLong())))
            if (score.trophies > 0) add(fig("wrapped.line.points_trophies", WrappedValue.Count(score.trophies.toLong())))
        }
        return if (lines.size >= 2) WrappedSlide(WrappedSlideKind.EXPLORER_SCORE, lines = lines) else null
    }
}
