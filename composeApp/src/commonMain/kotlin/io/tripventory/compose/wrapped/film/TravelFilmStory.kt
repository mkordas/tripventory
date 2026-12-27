package io.tripventory.compose.wrapped.film

import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.shared.domain.wrapped.TravelFilmCaptions
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmHighlight
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmHighlights
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmStats
import kotlin.math.roundToInt

/** `Paris CDG`: two airports of one city stay apart where the film knows their codes. */
internal val TravelFilmPoint.title: String? get() = listOfNotNull(name, code.takeIf { it != name }).joinToString(" ").ifEmpty { null }

/** Label of a highlight in the selector. A null [kind] is the whole year. */
internal fun travelFilmHighlightLabel(kind: TravelFilmHighlightKind?): String = when (kind) {
    null -> UiTextTravelFilm.HIGHLIGHT_YEAR
    TravelFilmHighlightKind.PEAK_MONTH -> UiTextTravelFilm.HIGHLIGHT_PEAK
    TravelFilmHighlightKind.LONGEST_FLIGHT -> UiTextTravelFilm.HIGHLIGHT_LONGEST
    TravelFilmHighlightKind.NEW_PLACES -> UiTextTravelFilm.HIGHLIGHT_NEW
    TravelFilmHighlightKind.TOP_AIRPORT -> UiTextTravelFilm.HIGHLIGHT_AIRPORT
    TravelFilmHighlightKind.TOP_ROUTE -> UiTextTravelFilm.HIGHLIGHT_ROUTE
    TravelFilmHighlightKind.DISTANCE -> UiTextTravelFilm.HIGHLIGHT_DISTANCE
}

/** All words of one highlight. The preview, the exported picture and the spoken description read the same object. */
internal class TravelFilmStory private constructor(
    val kind: TravelFilmHighlightKind,
    val headline: String,
    /** The large line of the opening. When it is only the year, the answer waits for the last picture. */
    val opening: String,
    /** One large answer, or two figures side by side. */
    val figures: List<Pair<String, String?>>,
    val secondary: String? = null,
    /** Flags before and after [secondary]. */
    val ends: Pair<TravelFilmPoint, TravelFilmPoint>? = null,
    val detail: String? = null,
    val flags: List<TravelFilmPoint> = emptyList(),
    val caption: String?,
    val tickerCaption: String,
) {
    /** Everything the last picture says, in reading order. */
    val spoken: String = (listOf(headline) + figures.map { (value, noun) -> listOfNotNull(value, noun).joinToString(" ") } + listOfNotNull(secondary, detail, caption)).joinToString(". ")

    companion object {
        fun of(film: TravelFilmData, words: TravelFilmWords): TravelFilmStory? {
            val highlight = film.highlight ?: return null
            val stats = TravelFilmStats.of(film)
            val year = film.year.toString()
            val flights = "${number(film.legs.size, words)} ${words.storyCount(UiTextTravelFilm.STAT_FLIGHTS, film.legs.size)}"
            val km = stats.air?.takeIf { it.complete }?.let { travelFilmKm(it.km, it.estimated, words.locale) }
            val caption = TravelFilmCaptions.keyFor(film)?.let { words.story(it) }
            fun headline(key: String) = words.story(key)
            return when (highlight.kind) {
                TravelFilmHighlightKind.PEAK_MONTH -> {
                    val month = words.month(highlight.month ?: return null)
                    TravelFilmStory(highlight.kind, headline(UiTextTravelFilm.HEADLINE_PEAK), month, listOf(month to null), flights, detail = km, caption = caption, tickerCaption = "$month $year")
                }
                TravelFilmHighlightKind.LONGEST_FLIGHT -> {
                    val leg = film.legs.single()
                    val codes = listOfNotNull(leg.from.code, leg.to.code).takeIf { it.size == 2 }?.joinToString(" → ")
                    TravelFilmStory(highlight.kind, headline(UiTextTravelFilm.HEADLINE_LONGEST), year, listOf((km ?: return null) to null),
                        "${leg.from.name ?: leg.from.code ?: "?"} → ${leg.to.name ?: leg.to.code ?: "?"}", leg.from to leg.to,
                        listOfNotNull(codes, date(film.year, highlight, words)).joinToString(" · ").ifEmpty { null }, caption = caption, tickerCaption = codes ?: year)
                }
                TravelFilmHighlightKind.NEW_PLACES -> {
                    val countries = highlight.newCountries.orEmpty()
                    val airports = highlight.places.size
                    TravelFilmStory(highlight.kind, headline(UiTextTravelFilm.HEADLINE_NEW), year, listOfNotNull(
                        (number(countries.size, words) to words.storyCount(UiTextTravelFilm.STAT_NEW_COUNTRIES, countries.size)).takeIf { countries.isNotEmpty() },
                        number(airports, words) to words.storyCount(UiTextTravelFilm.STAT_NEW_AIRPORTS, airports),
                    ), flags = countries, caption = caption, tickerCaption = words.story(UiTextTravelFilm.TICKER_NEW_AIRPORTS))
                }
                TravelFilmHighlightKind.TOP_AIRPORT -> {
                    val hub = highlight.places.single()
                    val code = hub.code ?: return null
                    TravelFilmStory(highlight.kind, headline(UiTextTravelFilm.HEADLINE_AIRPORT), code, listOf(code to null), flights,
                        detail = listOfNotNull(hub.name, words.country(hub)).joinToString(", ").ifEmpty { null }, caption = caption, tickerCaption = "$code · $year")
                }
                TravelFilmHighlightKind.TOP_ROUTE -> {
                    val (a, b) = highlight.places
                    val route = "${a.code} ↔ ${b.code}"
                    TravelFilmStory(highlight.kind, headline(UiTextTravelFilm.HEADLINE_ROUTE), route, listOf(route to null), flights,
                        detail = listOfNotNull(a.name, b.name).takeIf { it.size == 2 }?.joinToString(" ↔ "), caption = caption, tickerCaption = "$route · $year")
                }
                TravelFilmHighlightKind.DISTANCE -> {
                    val laps = (stats.air ?: return null).km / TravelFilmHighlights.EARTH_CIRCUMFERENCE_KM
                    val scale = if (laps >= 1) words.story(UiTextTravelFilm.EARTH_LAPS, words.decimal(laps)) else words.story(UiTextTravelFilm.EARTH_SHARE, (laps * 100).roundToInt().coerceAtMost(99))
                    TravelFilmStory(highlight.kind, headline(UiTextTravelFilm.HEADLINE_DISTANCE), year, listOf((km ?: return null) to null), scale, detail = flights, caption = caption, tickerCaption = year)
                }
            }
        }

        private fun number(n: Int, words: TravelFilmWords) = MotionNumberFormat.format(n.toLong(), words.locale)

        private fun date(year: Int, highlight: TravelFilmHighlight, words: TravelFilmWords): String {
            val month = highlight.month ?: return year.toString()
            val day = highlight.day ?: return "${words.month(month)} $year"
            fun two(n: Int) = n.toString().padStart(2, '0')
            return words.date("$year-${two(month)}-${two(day)}")
        }
    }
}
