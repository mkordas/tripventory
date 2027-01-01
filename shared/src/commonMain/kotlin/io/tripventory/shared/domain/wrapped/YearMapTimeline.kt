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
    /** One of the few countries that the film stays at. */
    val held: Boolean = true,
)

/** One position of the camera, for one country or for several that follow each other in the same part of the world. */
data class YearMapSight(val countries: List<YearMapCountry>, val startMicros: Long, /** Travel of the camera to this position. */ val travelMicros: Long)

/**
 * The time axis of "My year on the map". Everything follows from the absolute time, so any frame can be drawn on its own and the
 * preview, the cover and the MP4 cannot drift apart. Every country of the year appears with its name, in the order of the
 * calendar, and the figure grows by one with each name: a figure that jumps looks like lost countries.
 *
 * @param anchor latitude and longitude of a country, used only to choose countries far apart to stay at.
 * @param group cuts the countries of the year, kept in their order, into parts that one position of the camera can show.
 */
class YearMapTimeline(
    val film: YearMapFilmData, anchor: (String) -> Pair<Double, Double>? = { null },
    group: (List<YearMapCountry>) -> List<List<YearMapCountry>> = { listOf(it) },
) {
    /** Up to three countries get a slow stop each. With more, names follow each other quickly and the film stays at a few. */
    val brisk: Boolean = film.visited.size > FEW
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
        val groups = if (visited.size > ALL_HELD) group(visited) else visited.map { listOf(it) }
        check(groups.flatten() == visited) { "Every country of the year once and in its order" }
        val held = if (visited.size <= ALL_HELD) visited.toSet() else choose(visited, FEW, anchor).toSet()
        val usual = when {
            film.figuresOnly || film.inYear == 1 -> 10_000_000L
            film.inYear <= 8 -> 15_000_000L
            else -> 20_000_000L
        }
        // Unscaled pace: the way to each part of the world, then the names.
        fun travel(i: Int) = if (i == 0) TRAVEL_FIRST else TRAVEL
        fun name(country: YearMapCountry, first: Boolean) = if (country in held) HELD else NAME + if (first) ARRIVAL else 0L
        val needed = if (!brisk) 0L else groups.withIndex().sumOf { (i, g) -> travel(i) + g.withIndex().sumOf { (n, c) -> name(c, n == 0) } }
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
        if (!brisk) visited.forEachIndexed { i, country ->
            val length = window / visited.size
            val start = openMicros + length * i
            sights += YearMapSight(listOf(country), start, CAMERA)
            reveals[country.key] = start + CAMERA - 150_000L
            moments += YearMapMoment(country, start, if (i == visited.lastIndex) overviewMicros else start + length, start + CAMERA)
        } else {
            var passed = 0L
            fun at(unscaled: Long) = openMicros + (unscaled.toDouble() * window / needed).toLong()
            groups.forEachIndexed { i, countries ->
                val start = at(passed)
                // The camera brakes long, so a name may come before the last pixels of the way.
                sights += YearMapSight(countries, start, (at(travel(i)) - openMicros) * 3 / 2)
                passed += travel(i)
                countries.forEachIndexed { n, country ->
                    val settled = at(passed)
                    passed += name(country, n == 0)
                    val end = at(passed)
                    // The last name of a part stays while the camera starts to leave.
                    val stays = if (n == countries.lastIndex) minOf(at(passed + TRAVEL / 2) - end, 250_000L) else 0L
                    reveals[country.key] = settled - FILL_BRISK
                    moments += YearMapMoment(country, if (n == 0) start else settled, end + stays, settled, country in held)
                }
            }
        }
        this.moments = moments
        this.sights = sights
        this.reveals = reveals
        // A second stay glows once after everything that came before it has been shown.
        val returning = visited.filter { it.againIn != null }.sortedWith(compareBy({ it.againIn }, { it.key })).take(3)
        pulses = returning.mapIndexed { i, c -> c.key to overviewMicros + 1_000_000L + i * 350_000L }.toMap()
            .filterValues { it < finaleMicros - 300_000L }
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

    /** The first country, the milestone, then first visits that lie far from the stops chosen so far. Ties follow the calendar. */
    private fun choose(visited: List<YearMapCountry>, slots: Int, anchor: (String) -> Pair<Double, Double>?): List<YearMapCountry> {
        if (visited.isEmpty()) return emptyList()
        val picked = linkedSetOf(visited.first())
        film.milestone?.let { m -> visited.firstOrNull { it.key == m.key }?.let(picked::add) }
        while (picked.size < minOf(slots, visited.size)) {
            picked += visited.filter { it !in picked }.maxBy { c ->
                val here = anchor(c.key)
                val apart = if (here == null) 0.0 else picked.mapNotNull { anchor(it.key) }.minOfOrNull { degrees(here, it) } ?: 0.0
                apart.coerceAtMost(70.0) + if (c.status == YearMapStatus.NEW) 45.0 else 0.0
            }
        }
        return visited.filter { it in picked }
    }

    private fun degrees(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val r = kotlin.math.PI / 180
        val h = kotlin.math.sin(a.first * r) * kotlin.math.sin(b.first * r) +
            kotlin.math.cos(a.first * r) * kotlin.math.cos(b.first * r) * kotlin.math.cos((a.second - b.second) * r)
        return kotlin.math.acos(h.coerceIn(-1.0, 1.0)) / r
    }

    companion object {
        const val FPS = 60
        /** Travel of the camera to a stop. */
        const val CAMERA = 850_000L
        /** The colour runs in from the coast. */
        const val FILL = 550_000L
        /** The ring of the stamp, pressed once. */
        const val STAMP = 220_000L
        private const val FILL_BRISK = 150_000L
        /** How many countries the film stays at; up to this many share the usual length. */
        private const val FEW = 3
        /** Up to this many countries each get a stop and a picture of their own. */
        private const val ALL_HELD = 5
        /** A name in a quick row; [ARRIVAL] more for the first one of a new part of the world, [HELD] for one the film stays at. */
        private const val NAME = 360_000L
        private const val ARRIVAL = 90_000L
        private const val HELD = 1_250_000L
        private const val TRAVEL_FIRST = 850_000L
        private const val TRAVEL = 430_000L
        /** From the start of the finale to the end of the film. */
        private const val ENDING = 4_000_000L
        /** The longest film of the output profile. */
        private const val LONGEST = 60_000_000L
    }
}
