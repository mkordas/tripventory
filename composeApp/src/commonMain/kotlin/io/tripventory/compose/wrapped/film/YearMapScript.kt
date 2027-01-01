package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Rect
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextYearMap
import io.tripventory.compose.countNounForm
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.domain.wrapped.YearMapFilmData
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
        for (c in film.visited) add(listOfNotNull(country(c.key), c.month?.let(::month), status(c.status)?.lowercase()).joinToString(", "))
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
    val timeline = YearMapTimeline(film, YearMapGeometry.anchors(rings))
    val geometry = YearMapGeometry(rings, film)

    /** The whole world from edge to edge. */
    val world: YearMapCamera = run {
        // The edges of the map are open ocean; they may leave the picture unless an island of the film lies there.
        val edge = geometry.lands.values.maxOfOrNull { kotlin.math.abs(it.center.x) } ?: 0f
        YearMapCamera(0.0, 19.0, minOf(WORLD_WIDTH, 2 * YearMapProjection.HALF_WIDTH * 494.0 / edge.coerceAtLeast(0.01f)).coerceAtLeast(1000.0) / (2 * YearMapProjection.HALF_WIDTH), WORLD_FOCUS)
    }
    private val stops: List<YearMapCamera> = timeline.moments.map { frame(geometry.lands[it.country.key]?.main, 560f, 440f, CLOSEST, 806.0) ?: world }
    /** The first picture looks at the region of the first country, a little wider than its stop. Without places it is the same for everyone. */
    private val opening: YearMapCamera = timeline.moments.firstOrNull()?.let { geometry.lands[it.country.key] }?.let { land ->
        val (lon, lat) = geometry.unproject(land.center)
        YearMapCamera(lon * 0.97, lat * 0.9 + 1, minOf(stops.first().scale * 0.5, 980.0).coerceAtLeast(620.0), 900.0)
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

    private fun frame(box: Rect?, width: Float, height: Float, closest: Double, focusY: Double): YearMapCamera? {
        if (box == null) return null
        val (lon, lat) = geometry.unproject(box.center)
        val scale = minOf(width / box.width.coerceAtLeast(1e-4f), height / box.height.coerceAtLeast(1e-4f)).toDouble()
        return YearMapCamera(lon, lat, scale.coerceIn(world.scale * 1.15, closest), focusY)
    }

    /** A slow drift that the end of the film joins again, at the same place and the same speed. */
    private fun drift(micros: Long): YearMapCamera = opening.copy(lon = opening.lon + DRIFT * micros / 1e6)

    fun camera(micros: Long, reduced: Boolean = false): YearMapCamera {
        // Without movement the picture cuts once, softly covered by the change of the words.
        if (reduced) return if (micros >= timeline.finaleMicros) poster else world
        val t = timeline
        if (micros >= t.closeMicros) {
            val p = (micros - t.closeMicros).toDouble() / (t.totalMicros - t.closeMicros)
            return YearMapCamera.between(poster, drift(micros - t.totalMicros), 1 - (1 - p).pow(4))
        }
        var camera = drift(micros)
        for ((i, moment) in t.moments.withIndex()) if (micros > moment.startMicros) camera = YearMapCamera.between(camera, stops[i], ease(micros, moment.startMicros, YearMapTimeline.CAMERA))
        if (micros > t.overviewMicros) camera = YearMapCamera.between(camera, overview, ease(micros, t.overviewMicros, 950_000))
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
