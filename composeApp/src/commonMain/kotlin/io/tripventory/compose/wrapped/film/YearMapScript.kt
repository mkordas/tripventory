package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Rect
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextYearMap
import io.tripventory.compose.countNounForm
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.domain.wrapped.YearMapCountry
import io.tripventory.shared.domain.wrapped.YearMapFilmData
import io.tripventory.shared.domain.wrapped.YearMapPart
import io.tripventory.shared.domain.wrapped.YearMapStatus
import io.tripventory.shared.domain.wrapped.YearMapTimeline
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/** One figure of the last picture. [atLeast] is drawn as a plus sign and said in full. */
internal data class YearMapFigure(val role: Role, val value: Int, val label: String, private val said: String = value.toString(), val atLeast: Boolean = false) {
    enum class Role { NEW, YEAR, TOTAL }
    val shown: String get() = if (atLeast) "$value+" else value.toString()
    val spoken: String get() = "$said $label"
}

/** Every word of the picture and of its description, in the language of the film. */
internal class YearMapWords(private val strings: UiStrings) {
    val locale: String get() = strings.language.code
    fun text(key: String, vararg args: Any?): String = strings.text(key, *args)
    private fun count(key: String, n: Int) = text(key + countNounForm(locale, n.toLong()))

    fun country(key: String): String = TerritoryNames.nameFor(key, strings.language)
    /** Standing alone, a month starts with a capital in every language of the app. */
    fun month(month: Int): String = strings.monthName(month).replaceFirstChar { it.uppercase() }
    /** The noun alone, and the whole label of the main figure. */
    fun noun(n: Int): String = count(UiTextYearMap.COUNTRIES, n)
    val thisYear: String get() = text(UiTextYearMap.THIS_YEAR)
    fun countries(n: Int): String = "${noun(n)} $thisYear"
    fun fresh(n: Int): String = count(UiTextYearMap.NEW, n)
    fun year(film: YearMapFilmData): String = if (film.ongoing) text(UiTextYearMap.SO_FAR, film.year) else film.year.toString()

    fun opening(film: YearMapFilmData): String = when {
        film.ongoing -> year(film)
        film.onlyReturns -> text(UiTextYearMap.RETURNS_TITLE)
        (film.newCount ?: 0) >= STRONG -> "${film.newCount} ${count(UiTextYearMap.NEW_COUNTRIES, film.newCount!!)}"
        else -> text(UiTextYearMap.TITLE)
    }
    fun status(status: YearMapStatus): String? = when (status) {
        YearMapStatus.NEW -> text(UiTextYearMap.LABEL_NEW)
        YearMapStatus.RETURN -> text(UiTextYearMap.LABEL_RETURN)
        else -> null
    }

    /** The whole film in words, for a screen reader and for the transcript under the player. */
    fun transcript(film: YearMapFilmData): List<String> = buildList {
        add("${text(UiTextYearMap.TITLE)}, ${year(film)}")
        for ((c) in film.steps) add(listOfNotNull(country(c.key), c.month?.let(::month), status(c.status)?.lowercase()).joinToString(", "))
        film.milestone?.let { add("${text(UiTextYearMap.MILESTONE, it.number)}: ${country(it.key)}") }
        film.peakMonth?.let { add("${text(UiTextYearMap.PEAK)}: ${month(it)}") }
        add(figures(film).joinToString(", ") { it.spoken })
    }

    /** The figures of the last picture, the main one first. A figure that repeats another one is left out. */
    fun figures(film: YearMapFilmData): List<YearMapFigure> = listOfNotNull(
        YearMapFigure(YearMapFigure.Role.YEAR, film.inYear, countries(film.inYear)),
        film.newCount?.takeIf { it > 0 && film.inYear > 1 }?.let { YearMapFigure(YearMapFigure.Role.NEW, it, fresh(it)) },
        film.total?.takeIf { it > film.inYear }?.let {
            YearMapFigure(YearMapFigure.Role.TOTAL, it, text(UiTextYearMap.TOTAL), if (film.totalAtLeast) text(UiTextYearMap.AT_LEAST, it) else it.toString(), film.totalAtLeast)
        },
    )

    private companion object { const val STRONG = 5 }
}

/** The film made ready for drawing: where the camera is and how far the mask of the year is open at any moment. */
internal class YearMapScript(val film: YearMapFilmData, rings: List<WorldMapRing>) {
    val geometry = YearMapGeometry(rings, film)

    /** The whole world from edge to edge. */
    val world: YearMapCamera = run {
        // The edges of the map are open ocean; they may leave the picture unless an island of the film lies there.
        val edge = geometry.lands.values.maxOfOrNull { kotlin.math.abs(it.center.x) } ?: 0f
        YearMapCamera(0.0, 19.0, minOf(WORLD_WIDTH, 2 * YearMapProjection.HALF_WIDTH * 494.0 / edge.coerceAtLeast(0.01f)).coerceAtLeast(1000.0) / (2 * YearMapProjection.HALF_WIDTH), WORLD_FOCUS)
    }
    val timeline = YearMapTimeline(film, ::parts)
    private val stops: List<YearMapCamera> = timeline.sights.map { look(it.countries) ?: world }
    /** The first picture looks at the region of the first country, a little wider than its stop. Without places it is the same for everyone. */
    private val opening: YearMapCamera = film.visited.firstOrNull()?.let { geometry.lands[it.key] }?.let { land ->
        val (lon, lat) = geometry.unproject(land.center)
        YearMapCamera(lon * 0.97, lat * 0.9 + 1, minOf((look(film.visited.take(1)) ?: world).scale * 0.5, 980.0).coerceAtLeast(620.0), 900.0)
    } ?: YearMapCamera(10.0, 24.0, 520.0, 900.0)
    private val box: Rect? = film.visited.mapNotNull { geometry.lands[it.key]?.main }.let { all ->
        all.reduceOrNull { a, b -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }
    }

    /**
     * A year within one region. On the whole world its countries would be a few pixels wide, so the film shows the world first and
     * ends on the region, with the world small beside it, as the recap of the Studio does.
     */
    val regional: Boolean = (frame(box, 700f, 380f, 1_100.0, WORLD_FOCUS)?.scale ?: 0.0) > world.scale * 2.2

    /** The map of the last picture and of the cover. */
    val poster: YearMapCamera = if (regional) frame(box, 700f, 380f, 1_100.0, WORLD_FOCUS)!! else world
    private val overview: YearMapCamera = run {
        val fit = frame(box, 800f, 480f, 900.0, 790.0) ?: world
        if (regional) world else if (fit.scale < world.scale * 1.25) world.copy(scale = world.scale * 1.12, lon = fit.lon * 0.3) else fit
    }

    /** The picture of a few countries together. Several islands close to each other may come closer than any single country. */
    private fun look(countries: List<YearMapCountry>): YearMapCamera? {
        val lands = countries.mapNotNull { geometry.lands[it.key] }
        val box = lands.map { it.main }.reduceOrNull { a, b -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }
        // An island alone in the ocean comes so close that it has a shape. Beside a mainland the coarser coast next to it sets the limit.
        if (lands.size < 2) return if (lands.any { it.small }) frame(lands.single().body, 190f, 190f, if (lands.single().remote) ISLAND else ISLANDS, 806.0) else frame(box, 560f, 440f, CLOSEST, 806.0)
        // Countries all around the world fit only on the whole map; a little closer would push some of them out of the picture.
        return frame(box, 660f, 420f, if (lands.all { it.small }) ISLANDS else CLOSEST, 806.0)?.takeIf { it.scale > world.scale * 1.16 }
    }

    /**
     * Cuts the year into parts that one picture shows, in the order of the calendar. Each part costs a flight, and each country
     * costs more the smaller it looks next to a picture of its own; the cheapest cut wins, so a tour of neighbours stays one
     * picture and a far country gets a new one.
     */
    private fun parts(visited: List<YearMapCountry>): List<YearMapPart> {
        val ideal = visited.map { c -> geometry.lands[c.key]?.let { if (it.small) ISLANDS else look(listOf(c))!!.scale } ?: world.scale }
        val best = DoubleArray(visited.size + 1)
        val from = IntArray(visited.size + 1)
        for (end in 1..visited.size) {
            best[end] = Double.MAX_VALUE
            for (start in end - 1 downTo 0) {
                val scale = look(visited.subList(start, end))?.scale ?: world.scale
                val cost = best[start] + 1 + (start until end).sumOf { maxOf(0.0, ln(ideal[it] / scale) / ln(2.0)) } * SMALL
                if (cost < best[end]) { best[end] = cost; from[end] = start }
            }
        }
        val cuts = generateSequence(visited.size) { from[it] }.takeWhile { it > 0 }.map { visited.subList(from[it], it) }.toList().reversed()
        val cameras = cuts.map { look(it) ?: world }
        // A flight to the other side of the world takes longer than one to the neighbours, so none of them tears the picture.
        return cuts.mapIndexed { i, countries -> YearMapPart(countries, if (i == 0) 0L else ((0.33 + 0.21 * YearMapCamera.length(cameras[i - 1], cameras[i])) * 1e6).toLong().coerceIn(550_000L, 1_500_000L)) }
    }

    private fun frame(box: Rect?, width: Float, height: Float, closest: Double, focusY: Double): YearMapCamera? {
        if (box == null) return null
        val (lon, lat) = geometry.unproject(box.center)
        val scale = minOf(width / box.width.coerceAtLeast(1e-4f), height / box.height.coerceAtLeast(1e-4f)).toDouble()
        return YearMapCamera(lon, lat, scale.coerceIn(world.scale * 1.15, closest), focusY)
    }

    /** A slow drift that the end of the film joins again, at the same place and the same speed. */
    private fun drift(micros: Long): YearMapCamera = opening.copy(lon = opening.lon + DRIFT * micros / 1e6)

    private fun YearMapCamera.closer(share: Double) = copy(scale = scale * exp(CREEP * share))

    fun camera(micros: Long, reduced: Boolean = false): YearMapCamera {
        // Without movement the picture cuts once, softly covered by the change of the words.
        if (reduced) return if (micros >= timeline.finaleMicros) poster else world
        val t = timeline
        if (micros >= t.closeMicros) {
            val p = (micros - t.closeMicros).toDouble() / (t.totalMicros - t.closeMicros)
            return YearMapCamera.between(poster, drift(micros - t.totalMicros), 1 - (1 - p).pow(4))
        }
        var camera = drift(micros)
        if (!t.brisk) { for ((i, sight) in t.sights.withIndex()) if (micros > sight.startMicros) camera = YearMapCamera.between(camera, stops[i], ease(micros, sight.startMicros, sight.travelMicros)) }
        else if (micros > t.sights.first().startMicros) {
            // Each flight ends before the next one begins. In between the picture still comes a little closer, so it never freezes.
            val i = t.sights.indexOfLast { micros > it.startMicros }
            val sight = t.sights[i]
            val start = if (i == 0) camera else stops[i - 1].closer(1.0)
            val until = t.sights.getOrNull(i + 1)?.startMicros ?: t.overviewMicros
            camera = YearMapCamera.between(start, stops[i], YearMapCamera.smooth(((micros - sight.startMicros).toDouble() / sight.travelMicros).coerceIn(0.0, 1.0)))
                .closer(YearMapCamera.smooth(((micros - sight.startMicros).toDouble() / (until - sight.startMicros)).coerceIn(0.0, 1.0)))
        }
        if (micros > t.overviewMicros) camera = YearMapCamera.between(camera, overview,
            if (t.brisk) YearMapCamera.smooth(((micros - t.overviewMicros) / 1_400_000.0).coerceIn(0.0, 1.0)) else ease(micros, t.overviewMicros, 950_000))
        // The last move ends before the figures of the poster stand still.
        if (micros > t.finaleMicros - 450_000) camera = YearMapCamera.between(camera, poster, ease(micros, t.finaleMicros - 450_000, 900_000))
        return camera
    }

    /** Size of the cut-out year: 1 is the first picture, [most] has carried every edge out of the picture. */
    fun opened(micros: Long, most: Float): Float {
        val t = timeline
        val p = when {
            micros < HOLD -> 0.0
            micros < t.openMicros -> ((micros - HOLD).toDouble() / (t.openMicros - HOLD)).pow(2.2)
            micros <= t.closeMicros -> 1.0
            else -> (1 - (micros - t.closeMicros).toDouble() / (t.totalMicros - t.closeMicros)).pow(2.2)
        }
        return exp(ln(most) * p).toFloat()
    }

    companion object {
        const val WORLD_WIDTH = 1140.0
        const val WORLD_FOCUS = 742.0
        private const val CLOSEST = 2300.0
        private const val ISLANDS = 7000.0
        private const val ISLAND = 22_000.0
        /** Share by which the picture comes closer while it stays. */
        private const val CREEP = 0.05
        /** What it costs to show a country at half the size that it could have, against one more flight. */
        private const val SMALL = 0.4
        private const val DRIFT = 2.2
        private const val HOLD = 620_000L

        /** Starts gently, brakes longer, never springs back. */
        fun ease(micros: Long, start: Long, length: Long): Double {
            val t = ((micros - start).toDouble() / length).coerceIn(0.0, 1.0)
            val s = 1 - (1 - t).pow(1.35)
            return s * s * s * (s * (s * 6 - 15) + 10)
        }
    }
}

/** The sign of the app, cut from the published icon, as the signature of the tool. */
internal const val YEAR_MAP_MARK = "files/brand/mark.png"
