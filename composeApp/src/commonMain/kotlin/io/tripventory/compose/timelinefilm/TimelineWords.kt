package io.tripventory.compose.timelinefilm

import io.tripventory.compose.UiStrings
import io.tripventory.compose.countNounForm
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.domain.timeline.TimelineJourneys
import io.tripventory.shared.domain.timeline.TimelineMode
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelineTrip
import kotlin.math.roundToLong

/** Every word of the film in one language. The picture, the transcript and the description are made of the same words. */
internal class TimelineWords(val strings: UiStrings, val names: TimelinePlaceNames) {
    fun text(key: String, vararg args: Any?): String = strings.text(key, *args)
    fun count(key: String, n: Int): String = text(key + countNounForm(strings.language.code, n.toLong()), n)
    fun country(key: String): String = TerritoryNames.nameFor(key, strings.language)
    /** A country, or islands people speak of by their own name. */
    fun land(key: String): String = if (key.startsWith(TimelineJourneys.REGION)) text("timeline.region.${key.removePrefix(TimelineJourneys.REGION)}") else country(key)
    fun place(id: String): String = names.name(id)
    /** `year * 12 + month0` as a month standing alone. */
    fun month(month: Int): String = strings.monthName(month % 12 + 1).replaceFirstChar { it.uppercase() }
    fun monthYear(month: Int): String = "${month(month)} ${month / 12}"
    fun mode(mode: TimelineMode): String = text("timeline.mode.${mode.name.lowercase()}")
    fun kind(kind: TimelinePlaceKind): String = text("timeline.kind.${kind.name.lowercase()}")

    fun kilometres(km: Double): String = text("timeline.km", km.toLong().toString().reversed().chunked(3).joinToString("\u00a0").reversed())
    /** 5,9× – cut and never rounded up, so nothing is reached before it is. */
    fun times(n: Double): String = tenths(n) + "×"
    private fun tenths(n: Double) = (n * 10 + 1e-9).toLong().let { "${it / 10}${if (strings.language.code == "en") "." else ","}${it % 10}" }
    /** How far that was: to the Moon when it was, otherwise round the earth, and for a short way its share. */
    fun distance(plan: TimelinePlan): String = when {
        plan.moon -> text("timeline.film.to_moon")
        plan.laps >= 1 -> text("timeline.film.laps", times(plan.laps))
        else -> text("timeline.film.part", (plan.laps * 100).roundToLong().coerceAtLeast(1))
    }

    /** The name of a journey in the list: where to, and when. */
    fun trip(trip: TimelineTrip): String {
        val what = trip.lands.take(3).map { land(it.key) }.ifEmpty { listOfNotNull(trip.town?.let(::place)) }.ifEmpty { listOf(kilometres(trip.km)) }
        return what.joinToString(" · ") + (if (trip.lands.size > 3) " +${trip.lands.size - 3}" else "") + ", " + strings.monthName(trip.month % 12 + 1)
    }

    /** The film in words. Nothing is here that the picture does not show. */
    fun transcript(plan: TimelinePlan): List<String> = buildList {
        add(text("timeline.film.year", plan.year) + " " + text("timeline.film.line"))
        for (title in plan.titles) {
            val towns = plan.labels.filter { it.from in title.from until title.to }.map { it.town }.filter { it != title.town }.distinct()
            val lands = title.lands.map(::land) + listOfNotNull(title.town?.let(::place))
            add(month(plan.month(title.from + 1.0)) + ": " + lands.joinToString(" · ") + if (towns.isEmpty()) "" else " – " + towns.joinToString(", ", transform = ::place))
        }
        add(kilometres(plan.km) + ". " + distance(plan))
    }

    fun spoken(plan: TimelinePlan): String = transcript(plan).joinToString(" ") { it.trimEnd('.') + "." }

    /** A short caption for a post, only with what the last picture says. */
    fun description(plan: TimelinePlan): String = "${text("timeline.film.year", plan.year).trimEnd('.')}: ${kilometres(plan.km)}. ${distance(plan)}. ${text("timeline.publish.made")}"
}
