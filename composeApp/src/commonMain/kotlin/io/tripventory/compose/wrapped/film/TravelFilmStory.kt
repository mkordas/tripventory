package io.tripventory.compose.wrapped.film

import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmHighlight
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmHighlights
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmStats
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Label of a highlight in the selector. A null [kind] is the whole year. */
internal fun travelFilmHighlightLabel(kind: TravelFilmHighlightKind?): String = when (kind) {
    null -> UiTextTravelFilm.HIGHLIGHT_YEAR
    TravelFilmHighlightKind.PEAK_MONTH -> UiTextTravelFilm.HIGHLIGHT_PEAK
    TravelFilmHighlightKind.LONGEST_FLIGHT -> UiTextTravelFilm.HIGHLIGHT_LONGEST
    TravelFilmHighlightKind.NEW_PLACES -> UiTextTravelFilm.HIGHLIGHT_NEW
    TravelFilmHighlightKind.TOP_AIRPORT -> UiTextTravelFilm.HIGHLIGHT_AIRPORT
    TravelFilmHighlightKind.TOP_ROUTE -> UiTextTravelFilm.HIGHLIGHT_ROUTE
    TravelFilmHighlightKind.DISTANCE -> UiTextTravelFilm.HIGHLIGHT_DISTANCE
    TravelFilmHighlightKind.SINGLE_FLIGHT -> UiTextTravelFilm.HIGHLIGHT_FLIGHT
}

/** All words of one film. The preview, the exported picture and the spoken description read the same object. */
internal class TravelFilmStory private constructor(
    /** The large first line. It sets the tone; the facts follow. */
    val opening: String,
    /** What the film is about, above the running figure and above the answer. */
    val headline: String,
    /** The answer, as wide as the picture. */
    val hero: String,
    /** The answer is a great-circle figure. */
    val approximate: Boolean = false,
    /** What the answer counts, then what it means. Never more than four lines. */
    val lines: List<String>,
    /** Airport codes set as a block of type. */
    val codes: List<String> = emptyList(),
) {
    /** Everything the last picture says, in reading order. */
    val spoken: String = (listOf(headline, (if (approximate) "≈ " else "") + hero + " " + lines.firstOrNull().orEmpty()) + lines.drop(1) + codes.joinToString(" "))
        .filter { it.isNotBlank() }.joinToString(". ") { it.trim() }

    companion object {
        fun of(film: TravelFilmData, words: TravelFilmWords): TravelFilmStory {
            val stats = TravelFilmStats.of(film)
            val highlight = film.highlight ?: return year(film, stats, words)
            val year = film.year.toString()
            val flights = counted(film.legs.size, UiTextTravelFilm.STAT_FLIGHTS, words)
            val share = highlight.yearFlights.takeIf { it > film.legs.size }?.let { words.story(UiTextTravelFilm.OF_YEAR, number(film.legs.size, words), number(it, words)) }
            val air = stats.air?.takeIf { it.complete }
            val km = air?.let { travelFilmKm(it.km, it.estimated, words.locale) }
            fun line(vararg parts: String?) = parts.filterNotNull().joinToString(DOT).ifEmpty { null }
            fun story(opening: String, headline: String, hero: String, vararg lines: String?, approximate: Boolean = false, codes: List<String> = emptyList()) =
                TravelFilmStory(words.story(opening), "${words.story(headline)}$DOT$year", hero, approximate, lines.filterNotNull(), codes)
            return when (highlight.kind) {
                TravelFilmHighlightKind.PEAK_MONTH -> story(UiTextTravelFilm.OPENING_PEAK, UiTextTravelFilm.HEADLINE_PEAK, number(film.legs.size, words),
                    line(words.storyCount(UiTextTravelFilm.STAT_FLIGHTS, film.legs.size), highlight.month?.let(words::month)), line(km, share))
                TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> {
                    val leg = film.legs.single()
                    val longest = highlight.kind == TravelFilmHighlightKind.LONGEST_FLIGHT
                    val route = listOf(leg.from, leg.to).map { it.name ?: it.code ?: "?" }.joinToString(" → ")
                    TravelFilmStory(
                        if (longest) words.story(UiTextTravelFilm.OPENING_LONGEST) else words.story(UiTextTravelFilm.OPENING_FLIGHT, destination(leg.to)),
                        "${words.story(if (longest) UiTextTravelFilm.HEADLINE_LONGEST else UiTextTravelFilm.HEADLINE_FLIGHT)}$DOT$year",
                        number(leg.distanceKm ?: 0.0, words), leg.distanceEstimated,
                        listOfNotNull("km · $route", line(date(film.year, highlight, words), leg.distanceKm?.let { earth(it, words) })))
                }
                TravelFilmHighlightKind.NEW_PLACES -> {
                    val countries = highlight.newCountries.orEmpty().size
                    story(UiTextTravelFilm.OPENING_NEW, UiTextTravelFilm.HEADLINE_NEW, number(highlight.places.size, words),
                        words.storyCount(UiTextTravelFilm.STAT_NEW_AIRPORTS, highlight.places.size),
                        countries.takeIf { it > 0 }?.let { counted(it, UiTextTravelFilm.STAT_NEW_COUNTRIES, words) }, codes = highlight.places.mapNotNull { it.code })
                }
                TravelFilmHighlightKind.TOP_AIRPORT -> {
                    val hub = highlight.places.single()
                    val ends = film.legs.flatMap { listOfNotNull(it.from.code, it.to.code) }.distinct().size - 1
                    story(UiTextTravelFilm.OPENING_AIRPORT, UiTextTravelFilm.HEADLINE_AIRPORT, hub.code.orEmpty(),
                        line(hub.name, words.country(hub)), line(share ?: flights, counted(ends, UiTextTravelFilm.STAT_ROUTES, words)))
                }
                TravelFilmHighlightKind.TOP_ROUTE -> {
                    val (a, b) = highlight.places
                    story(UiTextTravelFilm.OPENING_ROUTE, UiTextTravelFilm.HEADLINE_ROUTE, "${number(film.legs.size, words)}×", "${a.code} ↔ ${b.code}",
                        listOfNotNull(a.name, b.name).takeIf { it.size == 2 }?.joinToString(" ↔ "), line(km, share))
                }
                TravelFilmHighlightKind.DISTANCE -> {
                    val total = air?.km ?: 0.0
                    val noun = if (total >= TravelFilmHighlights.EARTH_CIRCUMFERENCE_KM) UiTextTravelFilm.EARTH_AROUND else UiTextTravelFilm.EARTH_PART
                    story(UiTextTravelFilm.OPENING_DISTANCE, UiTextTravelFilm.HEADLINE_DISTANCE, laps(total, total, words), words.story(noun), line(km, flights), moon(total, words))
                }
            }
        }

        /** The film of the whole year speaks every language of the app; only its comparison is written in Polish and English. */
        private fun year(film: TravelFilmData, stats: TravelFilmStats, words: TravelFilmWords): TravelFilmStory {
            val title = "${words.text(UiTextTravelFilm.TITLE)} ${film.year}"
            fun counted(n: Int, noun: String) = if (n == 0) null else "${number(n, words)} ${words.count(noun, n)}"
            val flights = counted(stats.flights, UiTextTravelFilm.STAT_FLIGHTS)
            val ferries = counted(stats.ferries, UiTextTravelFilm.STAT_FERRIES)
            val helicopters = counted(stats.helicopters, UiTextTravelFilm.STAT_HELICOPTERS)
            val places = counted(stats.routePlaces, UiTextTravelFilm.STAT_PLACES)
            val sea = stats.sea?.let { "${travelFilmKm(it.km, it.estimated, words.locale)} ${words.text(UiTextTravelFilm.STAT_SEA)}" }
            val main = stats.air ?: stats.sea
            val byAir = stats.air != null
            val meaning = stats.air?.km?.takeIf { words.ownStory }?.let { km -> listOfNotNull(earth(km, words), moon(km, words)).joinToString(DOT).ifEmpty { null } }
            // Trips by car are often not recorded, so a number of them would be too low. The film shows them and does not count them.
            val rides = stats.flights + stats.ferries + stats.helicopters
            fun join(vararg parts: String?) = parts.filterNotNull().joinToString(DOT).ifEmpty { null }
            return TravelFilmStory(
                opening = if (words.ownStory) words.story(UiTextTravelFilm.OPENING_YEAR, film.year.toString()) else title,
                headline = title,
                hero = main?.let { number(it.km, words) } ?: number(if (rides > 0) rides else stats.routePlaces, words),
                approximate = main?.estimated == true,
                lines = if (main == null) {
                    val only = listOf(stats.flights to UiTextTravelFilm.STAT_FLIGHTS, stats.ferries to UiTextTravelFilm.STAT_FERRIES,
                        stats.helicopters to UiTextTravelFilm.STAT_HELICOPTERS).filter { it.first > 0 }.singleOrNull()
                    listOfNotNull(only?.let { (n, noun) -> words.count(noun, n) } ?: join(flights, ferries, helicopters) ?: words.count(UiTextTravelFilm.STAT_PLACES, stats.routePlaces), places.takeIf { rides > 0 })
                } else listOfNotNull("km ${words.text(if (byAir) UiTextTravelFilm.STAT_AIR else UiTextTravelFilm.STAT_SEA)}", join(flights, ferries, sea.takeIf { byAir }),
                    helicopters, meaning ?: places),
            )
        }

        /** [km] around the Earth: rounds, or a percentage when all of them, [total], are less than one round. */
        fun laps(km: Double, total: Double, words: TravelFilmWords): String {
            val laps = km / TravelFilmHighlights.EARTH_CIRCUMFERENCE_KM
            return if (total >= TravelFilmHighlights.EARTH_CIRCUMFERENCE_KM) "${words.decimal(laps)}×" else "${(laps * 100).roundToInt().coerceIn(0, 99)}%"
        }

        /** The city in the largest type, or its code when a word is too long or the display face lacks a letter. */
        private fun destination(point: TravelFilmPoint): String {
            val name = point.name.orEmpty()
            val fits = name.isNotBlank() && name.split(' ').let { words -> words.size <= MAX_CITY_WORDS && words.all { it.length <= MAX_CITY_WORD } } && name.all { it in ' '..'~' || it in '\u00A0'..'\u017F' || it == '\u2019' }
            return if (fits) name else point.code ?: name
        }

        private const val MAX_CITY_WORD = 14
        private const val MAX_CITY_WORDS = 4
        private const val DOT = " · "
        private const val MIN_SHARE = 0.01

        private fun number(n: Int, words: TravelFilmWords) = MotionNumberFormat.format(n.toLong(), words.locale)
        private fun number(km: Double, words: TravelFilmWords) = MotionNumberFormat.format(km.roundToLong(), words.locale)
        private fun counted(n: Int, noun: String, words: TravelFilmWords) = "${number(n, words)} ${words.storyCount(noun, n)}"
        private fun percent(share: Double) = (share * 100).roundToInt().coerceIn(1, 99)

        private fun earth(km: Double, words: TravelFilmWords): String? = (km / TravelFilmHighlights.EARTH_CIRCUMFERENCE_KM).let { laps ->
            if (laps >= 1) words.story(UiTextTravelFilm.EARTH_LAPS, words.decimal(laps)) else if (laps >= MIN_SHARE) words.story(UiTextTravelFilm.EARTH_SHARE, percent(laps)) else null
        }

        private fun moon(km: Double, words: TravelFilmWords): String? = (km / TravelFilmHighlights.MOON_DISTANCE_KM).let { trips ->
            if (trips >= 1) words.story(UiTextTravelFilm.MOON_TIMES, words.decimal(trips)) else if (trips >= 0.05) words.story(UiTextTravelFilm.MOON_SHARE, percent(trips)) else null
        }

        private fun date(year: Int, highlight: TravelFilmHighlight, words: TravelFilmWords): String? {
            val month = highlight.month ?: return null
            val day = highlight.day ?: return "${words.month(month)} $year"
            fun two(n: Int) = n.toString().padStart(2, '0')
            return words.date("$year-${two(month)}-${two(day)}")
        }
    }
}
