package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WK.counted
import io.tripventory.shared.domain.wrapped.WK.fig
import io.tripventory.shared.domain.wrapped.WK.name
import io.tripventory.shared.domain.wrapped.WK.share

/** Landmark and top-sight slides. City visits are not listed (only attractions), and a sight list has no dates so it is lifetime only. */
internal object WrappedPlaceSlides {
    private const val CHART_YEARS = 16
    private const val KM_PER_DEGREE = 111.19

    private fun visits(input: WrappedInput, year: Int?) = input.places.filter { year == null || it.year == year }
    private fun metres(n: Int) = WrappedValue.Counted(n.toLong(), "wrapped.note.metres")
    private fun metresNote(n: Int) = WrappedNote(metres(n))

    fun landmarks(input: WrappedInput, year: Int?): WrappedSlide? {
        val all = visits(input, year)
        val distinct = all.distinctBy { it.id }
        if (distinct.size < 2) return null
        val highest = distinct.filter { it.elevationMeters != null }.maxWithOrNull(compareBy<WrappedPlace> { it.elevationMeters }.thenByDescending { it.name })
        val located = distinct.filter { it.latitude != null && it.longitude != null }
        val lines = buildList {
            add(fig("wrapped.line.places_found", WrappedValue.Count(distinct.size.toLong())))
            if (all.size > distinct.size) add(fig("wrapped.line.place_visits", WrappedValue.Count(all.size.toLong())))
            highest?.let { add(name("wrapped.line.highest_place", it.name, notes = listOf(metresNote(it.elevationMeters!!)))) }
            if (located.size >= 2) {
                add(name("wrapped.line.northernmost_place", located.maxWith(compareBy<WrappedPlace> { it.latitude!! }.thenByDescending { it.name }).name))
                add(name("wrapped.line.southernmost_place", located.minWith(compareBy<WrappedPlace> { it.latitude!! }.thenBy { it.name }).name))
            }
        }
        return WrappedSlide(WrappedSlideKind.LANDMARKS, lines = lines)
    }

    fun highestPlaces(input: WrappedInput, year: Int?): WrappedSlide? {
        val high = visits(input, year).filter { it.elevationMeters != null }.distinctBy { it.id }
            .sortedWith(compareByDescending<WrappedPlace> { it.elevationMeters }.thenBy { it.name })
        if (high.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.HIGHEST_PLACES,
            lines = listOf(fig("wrapped.line.highest_place", metres(high.first().elevationMeters!!))),
            ranking = high.take(5).map { WrappedRank(it.name, null, it.elevationMeters!!.toLong(), "wrapped.note.metres") }
        )
    }

    fun placesTimeline(input: WrappedInput, year: Int?): WrappedSlide? {
        val dated = visits(input, year).filter { it.year != null }
        if (dated.size < 3) return null
        val chart: List<WrappedBar>
        val busiestLine: WrappedLine
        if (year == null) {
            val perYear = dated.groupingBy { it.year!! }.eachCount()
            if (perYear.size < 2) return null
            val last = perYear.keys.max()
            val years = (maxOf(perYear.keys.min(), last - (CHART_YEARS - 1))..last)
            chart = years.map { WrappedBar(WrappedValue.Year(it), (perYear[it] ?: 0).toLong()) }
            val b = perYear.entries.filter { it.key in years }.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).first()
            busiestLine = WrappedLine("wrapped.line.busiest_year", WrappedValue.Year(b.key), WrappedLineKind.DATE, notes = listOf(counted(b.value, "wrapped.note.visits")))
        } else {
            val perMonth = dated.filter { it.month != null }.groupingBy { it.month!! }.eachCount()
            if (perMonth.size < 2) return null
            chart = (1..12).map { WrappedBar(WrappedValue.Month(it), (perMonth[it] ?: 0).toLong()) }
            val b = perMonth.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).first()
            busiestLine = WrappedLine("wrapped.line.busiest_month", WrappedValue.Month(b.key), WrappedLineKind.DATE, notes = listOf(counted(b.value, "wrapped.note.visits")))
        }
        return WrappedSlide(
            WrappedSlideKind.PLACES_TIMELINE,
            lines = listOf(fig("wrapped.line.place_visits", WrappedValue.Count(dated.size.toLong())), busiestLine,
                fig("wrapped.line.places_found", WrappedValue.Count(dated.distinctBy { it.id }.size.toLong()))),
            chart = chart
        )
    }

    /** Places with an unusual accessibility or visitor profile; the tier only selects them, it is never printed. */
    fun hiddenGems(input: WrappedInput, year: Int?): WrappedSlide? {
        val perPlace = visits(input, year).filter { (it.tier ?: RarityTier.COMMON) >= RarityTier.RARE }.groupBy { it.id }
        if (perPlace.size < 3) return null
        val ranked = perPlace.values.map { it.first() to it.size }
            .sortedWith(compareByDescending<Pair<WrappedPlace, Int>> { it.first.tier!!.ordinal }.thenByDescending { it.second }.thenBy { it.first.name })
        return WrappedSlide(
            WrappedSlideKind.HIDDEN_GEMS,
            lines = listOf(fig("wrapped.line.hidden_gems", WrappedValue.Count(perPlace.size.toLong()))),
            ranking = ranked.take(5).map { WrappedRank(it.first.name, null, it.second.toLong(), "wrapped.note.visits") }
        )
    }

    fun mostRevisited(input: WrappedInput, year: Int?): WrappedSlide? {
        val again = visits(input, year).groupBy { it.id }.filter { it.value.size >= 2 }
        if (again.size < 3) return null
        val ranked = again.values.map { it.first().name to it.size }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        return WrappedSlide(
            WrappedSlideKind.MOST_REVISITED,
            lines = listOf(fig("wrapped.line.revisited_places", WrappedValue.Count(again.size.toLong()))),
            ranking = ranked.take(5).map { WrappedRank(it.first, null, it.second.toLong(), "wrapped.note.visits") }
        )
    }

    private fun seen(input: WrappedInput) = input.sights.filter { it.visited }

    fun sightsProgress(input: WrappedInput, year: Int?): WrappedSlide? {
        val seen = seen(input)
        val total = input.sights.size
        if (year != null || total < 10 || seen.isEmpty()) return null
        val best = seen.minWith(compareBy<WrappedSight> { it.rank }.thenBy { it.name })
        val highest = seen.filter { it.elevationMeters != null }.maxWithOrNull(compareBy<WrappedSight> { it.elevationMeters }.thenByDescending { it.name })
        val lines = buildList {
            add(fig("wrapped.line.sights_seen", WrappedValue.Progress(seen.size, total)))
            add(fig("wrapped.line.set_percent", WrappedValue.Percent(share(seen.size, total))))
            add(name("wrapped.line.best_sight", best.name, best.country, listOf(counted(best.rank, "wrapped.note.rank"))))
            highest?.let { add(name("wrapped.line.highest_sight", it.name, it.country, listOf(metresNote(it.elevationMeters!!)))) }
        }
        return WrappedSlide(WrappedSlideKind.SIGHTS_PROGRESS, lines = lines)
    }

    fun topSightsSeen(input: WrappedInput, year: Int?): WrappedSlide? {
        val seen = seen(input).sortedWith(compareBy<WrappedSight> { it.rank }.thenBy { it.name })
        val total = input.sights.size
        if (year != null || total < 10 || seen.size < 3) return null
        return WrappedSlide(
            WrappedSlideKind.TOP_SIGHTS_SEEN,
            lines = listOf(fig("wrapped.line.sights_seen", WrappedValue.Count(seen.size.toLong()))),
            ranking = seen.take(5).map { WrappedRank(it.name, it.country, it.rank.toLong(), "wrapped.note.rank", fraction = (1f - (it.rank - 1f) / total).coerceIn(0.1f, 1f)) }
        )
    }

    fun sightExtremes(input: WrappedInput, year: Int?): WrappedSlide? {
        val located = seen(input).filter { it.latitude != null && it.longitude != null }
        val highest = seen(input).filter { it.elevationMeters != null }.maxWithOrNull(compareBy<WrappedSight> { it.elevationMeters }.thenByDescending { it.name })
        if (year != null || located.size < 3 || highest == null) return null
        val reach = (located.maxOf { it.latitude!! } - located.minOf { it.latitude!! }) * KM_PER_DEGREE
        val lines = buildList {
            add(fig("wrapped.line.highest_sight", metres(highest.elevationMeters!!)))
            add(name("wrapped.line.highest_sight_name", highest.name, highest.country))
            add(name("wrapped.line.northernmost_sight", located.maxWith(compareBy<WrappedSight> { it.latitude!! }.thenByDescending { it.name }).name))
            add(name("wrapped.line.southernmost_sight", located.minWith(compareBy<WrappedSight> { it.latitude!! }.thenBy { it.name }).name))
            if (reach >= 500) add(fig("wrapped.line.ns_reach", WrappedValue.Kilometres(reach.toLong())))
        }
        return WrappedSlide(WrappedSlideKind.SIGHT_EXTREMES, lines = lines)
    }
}
