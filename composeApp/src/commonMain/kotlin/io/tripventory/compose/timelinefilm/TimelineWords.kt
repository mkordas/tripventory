package io.tripventory.compose.timelinefilm

import io.tripventory.compose.UiStrings
import io.tripventory.compose.countNounForm
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.domain.timeline.TimelineFigure
import io.tripventory.shared.domain.timeline.TimelineHook
import io.tripventory.shared.domain.timeline.TimelineHookKind
import io.tripventory.shared.domain.timeline.TimelineMode
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelineRecordKind
import io.tripventory.shared.domain.timeline.TimelineScene
import io.tripventory.shared.domain.timeline.TimelineSceneKind
import io.tripventory.shared.domain.timeline.TimelineShotRole

/** What one scene says: a small line above, the large one, and a quiet one below. */
internal data class TimelineCaption(val label: String?, val title: String, val detail: String?)

/** Every word of the film in one language. The picture, the transcript and the description are made of the same words. */
internal class TimelineWords(val strings: UiStrings, val names: TimelinePlaceNames) {
    fun text(key: String, vararg args: Any?): String = strings.text(key, *args)
    fun count(key: String, n: Int): String = text(key + countNounForm(strings.language.code, n.toLong()), n)
    fun country(key: String): String = TerritoryNames.nameFor(key, strings.language)
    fun place(id: String): String = names.name(id)
    /** `year * 12 + month0` as a month standing alone. */
    fun month(month: Int): String = strings.monthName(month % 12 + 1).replaceFirstChar { it.uppercase() }
    fun mode(mode: TimelineMode): String = text("timeline.mode.${mode.name.lowercase()}")
    fun kind(kind: TimelinePlaceKind): String = text("timeline.kind.${kind.name.lowercase()}")
    fun kilometres(n: Int): String = text("timeline.km", grouped(n))
    private fun grouped(n: Int) = if (n < 10_000) n.toString() else n.toString().let { it.dropLast(3) + "\u00a0" + it.takeLast(3) }

    fun date(month: Int, plan: TimelinePlan): String = if (plan.years?.let { it.first != it.last } == true) "${month(month)} ${month / 12}" else month(month)
    fun range(plan: TimelinePlan): String = plan.years?.let { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" } ?: ""
    /** Nothing when the opening has nothing certain to say; the map then opens alone. */
    fun hook(hook: TimelineHook): String = when (hook.kind) {
        TimelineHookKind.TRANSFER -> text("timeline.hook.${hook.modes.joinToString("_") { it.name.lowercase() }}")
        TimelineHookKind.FARTHEST -> text("timeline.hook.farthest", kilometres(hook.a))
        TimelineHookKind.ISLANDS -> text("timeline.hook.in_days", count("timeline.count.islands", hook.a), hook.b)
        TimelineHookKind.COUNTRIES_DAYS -> text("timeline.hook.in_days", count("timeline.count.countries", hook.a), hook.b)
        TimelineHookKind.MODES_DAY -> text("timeline.hook.modes", hook.a)
        TimelineHookKind.RETURN -> text("timeline.return", hook.a)
        TimelineHookKind.MAP -> text("timeline.title")
    }

    fun caption(scene: TimelineScene, plan: TimelinePlan, kind: TimelinePlaceKind?): TimelineCaption {
        val date = scene.month?.let { date(it, plan) }
        val lands = scene.countries.take(3).joinToString(" · ", transform = ::country)
        return when (scene.kind) {
            TimelineSceneKind.PLACE -> TimelineCaption(kind?.takeIf { it != TimelinePlaceKind.CITY }?.let(::kind) ?: country(scene.countries.first()), place(scene.place!!), date)
            TimelineSceneKind.CROSSING -> if (scene.ends.isEmpty()) TimelineCaption(lands, text("timeline.scene.crossing"), date)
                else TimelineCaption(text("timeline.scene.crossing"), scene.ends.joinToString(" – ", transform = ::place), date)
            TimelineSceneKind.DAY -> TimelineCaption(lands, text("timeline.scene.day"), date)
            TimelineSceneKind.RETURN -> TimelineCaption(scene.place?.let(::place) ?: lands, text("timeline.return", scene.value), listOfNotNull(scene.monthBefore?.let { dated(it) }, scene.month?.let { dated(it) }).joinToString(" → "))
            TimelineSceneKind.TRAIL -> TimelineCaption(lands, scene.modes.firstOrNull()?.let(::mode) ?: text("timeline.scene.trail"), text("timeline.scene.trail_km", kilometres(scene.value)))
            TimelineSceneKind.RECORD -> when (scene.record!!) {
                TimelineRecordKind.FARTHEST_PAIR -> TimelineCaption(text("timeline.record.farthest"), kilometres(scene.value), scene.place!!.split(' ').joinToString(" – ", transform = ::place))
                TimelineRecordKind.NORTHERNMOST -> TimelineCaption(text("timeline.record.north"), place(scene.place!!), date)
                TimelineRecordKind.COUNTRIES_WEEK -> TimelineCaption(date, text("timeline.hook.in_days", count("timeline.count.countries", scene.value), scene.monthBefore ?: 7), scene.countries.joinToString(" · ", transform = ::country))
                TimelineRecordKind.MODES_DAY -> TimelineCaption(date, text("timeline.hook.modes", scene.value), lands)
                TimelineRecordKind.LONGEST_RETURN -> TimelineCaption(text("timeline.record.return"), text("timeline.return", scene.value), scene.place?.let(::place) ?: lands)
                TimelineRecordKind.HERITAGE_TRIP -> TimelineCaption(date, count("timeline.count.heritage", scene.value), text("timeline.record.one_trip"))
            }
        }
    }
    /** A return needs the year as well: two Octobers are not one. */
    private fun dated(month: Int) = "${month(month)} ${month / 12}"

    fun figure(f: TimelineFigure): String = text("timeline.noun.${f.kind.name.lowercase()}" + countNounForm(strings.language.code, f.value.toLong()))

    /** The film in words. Nothing is here that the picture does not show. */
    fun transcript(plan: TimelinePlan, firstMonth: (String) -> Int?, kind: (TimelineScene) -> TimelinePlaceKind?): List<String> = buildList {
        add(listOf(text("timeline.title"), range(plan)).filter { it.isNotBlank() }.joinToString(" "))
        if (plan.hook.kind != TimelineHookKind.MAP) add(hook(plan.hook))
        val said = hashSetOf<String>()
        for (shot in plan.shots) when (shot.role) {
            TimelineShotRole.NAMES -> { add(shot.countries.joinToString(", ") { k -> listOfNotNull(country(k), firstMonth(k)?.let { date(it, plan) }).joinToString(", ") }); said += shot.countries }
            TimelineShotRole.SCENE -> { caption(shot.scene!!, plan, kind(shot.scene!!)).let { add(listOfNotNull(it.label, it.title, it.detail).joinToString(", ")) }; said += shot.countries }
            TimelineShotRole.SWEEP -> plan.countries.filter { it !in said }.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ", transform = ::country)) }
            else -> Unit
        }
        add(plan.figures.joinToString(", ") { "${it.value} ${figure(it)}" })
    }

    /** A short caption for a post, only with what the last picture says. */
    fun description(plan: TimelinePlan): String = "${text("timeline.title")} ${range(plan)}".trim() + ": " + plan.figures.joinToString(", ") { "${it.value} ${figure(it)}" } + ". " + text("timeline.publish.made")
}
