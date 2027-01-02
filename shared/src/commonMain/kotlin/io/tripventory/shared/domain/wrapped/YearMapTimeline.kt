package io.tripventory.shared.domain.wrapped

/** One country with its name on the screen. Times are microseconds from the start of the film. */
data class YearMapMoment(
    val country: YearMapCountry,
    /** The camera leaves for the country, or the name before it ends when both share one picture. */
    val startMicros: Long,
    /** The name leaves. */
    val endMicros: Long,
    /** The country has arrived; only now its name may appear. */
    val settledMicros: Long,
    /** A slow stop: every country of a short film, otherwise only a milestone. */
    val held: Boolean = true,
    /** The country was here before in this year: the name comes back, the figure stands still. */
    val again: Boolean = false,
)

/** Countries that one position of the camera shows, and the time that the way there needs at the usual pace. */
data class YearMapPart(val countries: List<YearMapCountry>, val travelMicros: Long = 650_000L)

/** One position of the camera, for one country or for several that follow each other in the same part of the world. */
data class YearMapSight(val countries: List<YearMapCountry>, val startMicros: Long, /** Travel of the camera to this position. */ val travelMicros: Long)

/**
 * The time axis of "My year on the map". Everything follows from the absolute time, so any frame can be drawn on its own and the
 * preview, the cover and the MP4 cannot drift apart. Every country of the year appears with its name, in the order of the
 * calendar, and the figure grows by one with each name: a figure that jumps looks like lost countries. A country visited again in
 * the year may appear once more; then the figure stands still.
 *
 * @param group cuts the countries of the year, kept in their order, into parts that one position of the camera can show.
 */
class YearMapTimeline(
    val film: YearMapFilmData, group: (List<YearMapCountry>) -> List<YearMapPart> = { listOf(YearMapPart(it)) },
) {
    /** Up to three countries get a slow stop each. With more, names follow each other in an even rhythm. */
    val brisk: Boolean = film.steps.size > FEW
    val totalMicros: Long
    /** The mask of the year is fully open. */
    val openMicros = 1_500_000L
    /** The mask starts to close; from here the film returns to its first frame. */
    val closeMicros: Long
    /** Every figure of the last picture is in place and nothing but the map light moves until [closeMicros]. */
    val posterMicros: Long
    /** The last picture starts to build. */
    val finaleMicros: Long
    /** The camera pulls back to the whole pattern. */
    val overviewMicros: Long

    val moments: List<YearMapMoment>
    val sights: List<YearMapSight>
    /** When each country of the year starts to light up. */
    val reveals: Map<String, Long>
    /** Time that the colour of one country needs. */
    val fillMicros: Long = if (brisk) FILL_BRISK else FILL
    /** Countries that return later in the year, with the time of their quiet pulse. */
    val pulses: Map<String, Long>

    init {
        val visited = film.visited
        val steps = film.steps
        val parts = if (brisk) group(steps.map { it.country }) else steps.map { YearMapPart(listOf(it.country)) }
        check(parts.flatMap { it.countries } == steps.map { it.country }) { "Every name of the year in its order" }
        // No stop without a reason: in a long row a country that stays longer than the others looks like a film that hangs.
        fun held(country: YearMapCountry) = steps.size <= ALL_HELD || (country.key == film.milestone?.key && country.status == YearMapStatus.NEW)
        val usual = when {
            film.figuresOnly || steps.size <= 1 -> 10_000_000L
            steps.size <= 8 -> 15_000_000L
            else -> 20_000_000L
        }
        // Unscaled pace: the way to each part of the world, then the names.
        fun lead(i: Int) = if (i == 0) LEAD_FIRST else parts[i].travelMicros * 78 / 100
        fun name(country: YearMapCountry, first: Boolean) = if (held(country)) HELD else NAME + if (first) ARRIVAL else 0L
        val needed = if (!brisk) 0L else parts.withIndex().sumOf { (i, p) -> lead(i) + p.countries.withIndex().sumOf { (n, c) -> name(c, n == 0) } }
        val ending = ENDING + if (usual == 10_000_000L) 1_000_000L else 2_500_000L
        // Whole half seconds leave room for music. A file may be a minute long; beyond that all names share the time that is left.
        val step = 500_000L
        totalMicros = maxOf(usual, (openMicros + needed + ending + step - 1) / step * step).coerceAtMost(LONGEST)
        closeMicros = totalMicros - 500_000L
        posterMicros = totalMicros - 3_500_000L
        finaleMicros = posterMicros - 500_000L
        overviewMicros = totalMicros - ending
        val window = overviewMicros - openMicros

        val moments = ArrayList<YearMapMoment>()
        val sights = ArrayList<YearMapSight>()
        val reveals = LinkedHashMap<String, Long>()
        if (!brisk) steps.forEachIndexed { i, (country, again) ->
            val length = window / steps.size
            val start = openMicros + length * i
            sights += YearMapSight(listOf(country), start, CAMERA)
            if (!again) reveals[country.key] = start + CAMERA - 150_000L
            moments += YearMapMoment(country, start, if (i == steps.lastIndex) overviewMicros else start + length, start + CAMERA, again = again)
        } else {
            var passed = 0L
            var next = 0
            fun at(unscaled: Long) = openMicros + (unscaled.toDouble() * window / needed).toLong()
            parts.forEachIndexed { i, (countries, travel) ->
                // The first way begins while the year still opens, so the film never waits on an empty map.
                val start = if (i == 0) openMicros - OVERLAP else at(passed)
                // The camera brakes softly, so a name may come before the last pixels of the way.
                sights += YearMapSight(countries, start, if (i == 0) OVERLAP + (at(LEAD_FIRST) - openMicros) * 5 / 4 else at(travel) - openMicros)
                passed += lead(i)
                countries.forEachIndexed { n, country ->
                    val settled = at(passed)
                    passed += name(country, n == 0)
                    val end = at(passed)
                    // The last name of a part stays while the camera starts to leave.
                    val stays = if (n == countries.lastIndex) minOf(at(passed + 200_000L) - end, 250_000L) else 0L
                    val again = steps[next++].again
                    if (!again) reveals[country.key] = settled - FILL_BRISK
                    moments += YearMapMoment(country, if (n == 0) start else settled, end + stays, settled, held(country), again)
                }
            }
        }
        this.moments = moments
        this.sights = sights
        this.reveals = reveals
        // A second stay glows once after everything that came before it has been shown.
        // With the repeated visits in the film it has already come back under its name.
        val returning = visited.filter { it.againIn != null && film.repeats.isEmpty() }.sortedWith(compareBy({ it.againIn }, { it.key })).take(3)
        pulses = returning.mapIndexed { i, c -> c.key to overviewMicros + 1_000_000L + i * 350_000L }.toMap()
            .filterValues { it < finaleMicros - 300_000L }
    }

    /** At both export frame rates every repeated-mode name must remain in the active moment,
     * after settling and before its fade or the next camera move. Six frames at 30 fps (or
     * twelve at 60 fps) are a deliberately conservative minimum, not a promise of reading speed. */
    fun hasReadableRepeatNames(): Boolean = moments.isNotEmpty() && listOf(30, 60).all { fps ->
        moments.withIndex().all { (i, m) ->
            val nextStart = moments.getOrNull(i + 1)?.startMicros ?: m.endMicros
            val shownFrom = m.settledMicros + if (brisk) 60_000L else 300_000L
            val shownUntil = minOf(nextStart, m.endMicros - if (brisk) 140_000L else 40_000L)
            if (shownUntil <= shownFrom) false else {
                val first = (shownFrom * fps + 999_999L) / 1_000_000L
                val lastExclusive = (shownUntil * fps + 999_999L) / 1_000_000L
                lastExclusive - first >= fps / 5
            }
        }
    }

    fun momentAt(micros: Long): YearMapMoment? = moments.lastOrNull { micros >= it.startMicros && micros < it.endMicros }

    /** How much of [key] is filled, 0 to 1. Linear; the painter shapes it. */
    fun fill(key: String, micros: Long): Float = reveals[key]?.let { ((micros - it).toFloat() / fillMicros).coerceIn(0f, 1f) } ?: 0f

    /** The running figure: a country counts once its colour has arrived. */
    fun countAt(micros: Long): Int = if (film.figuresOnly) ((micros - openMicros).toDouble() / (overviewMicros - openMicros)).coerceIn(0.0, 1.0).let { (it * film.inYear + 1e-9).toInt() }
        else reveals.values.count { micros >= it + fillMicros }

    fun frames(fps: Int): Int = (totalMicros * fps / 1_000_000L).toInt()
    /** The last frame lies one step before the end, which is the first frame again: a loop shows no frame twice. */
    fun microsAt(frame: Int, fps: Int = FPS): Long = frame.toLong() * 1_000_000L / fps

    companion object {
        const val FPS = 60
        // 52 seconds for names and movements within a sixty-second film. Keeping an
        // early bound also prevents excessive camera grouping for dense daily histories.
        const val MAX_REPEAT_STEPS = 150
        /** Travel of the camera to a stop. */
        const val CAMERA = 850_000L
        /** The colour runs in from the coast. */
        const val FILL = 550_000L
        /** The ring of the stamp, pressed once. */
        const val STAMP = 220_000L
        private const val FILL_BRISK = 150_000L
        private const val FEW = 3
        /** Up to this many countries each get a slow stop. */
        private const val ALL_HELD = 5
        /** A name in a quick row; [ARRIVAL] more for the first one of a new part of the world, [HELD] for a slow stop. */
        private const val NAME = 440_000L
        private const val ARRIVAL = 120_000L
        private const val HELD = 1_250_000L
        private const val LEAD_FIRST = 350_000L
        private const val OVERLAP = 500_000L
        /** From the start of the finale to the end of the film. */
        private const val ENDING = 4_000_000L
        /** The longest film of the output profile. */
        private const val LONGEST = 60_000_000L
    }
}
