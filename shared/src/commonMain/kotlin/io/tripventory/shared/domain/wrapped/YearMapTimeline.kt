package io.tripventory.shared.domain.wrapped

/** A stop of the camera at one named country. Times are microseconds from the start of the film. */
data class YearMapMoment(
    val country: YearMapCountry,
    val startMicros: Long,
    val endMicros: Long,
    /** The camera has settled; only now the name may appear. */
    val settledMicros: Long,
)

/**
 * The time axis of "My year on the map". Everything follows from the absolute time, so any frame can be drawn on its own and the
 * preview, the cover and the MP4 cannot drift apart. Cuts lie on a grid of half a second, which leaves room for music.
 *
 * @param anchor latitude and longitude of a country, used only to choose stops far apart.
 */
class YearMapTimeline(val film: YearMapFilmData, anchor: (String) -> Pair<Double, Double>? = { null }) {
    val totalMicros: Long = when {
        film.figuresOnly || film.inYear == 1 -> 10_000_000L
        film.inYear <= 8 -> 15_000_000L
        else -> 20_000_000L
    }
    /** The mask of the year is fully open. */
    val openMicros = 1_500_000L
    /** The mask starts to close; from here the film returns to its first frame. */
    val closeMicros = totalMicros - 500_000L
    /** Every figure of the last picture is in place and nothing but the map light moves until [closeMicros]. */
    val posterMicros = totalMicros - 3_500_000L
    /** The last picture starts to build. */
    val finaleMicros = posterMicros - 500_000L
    /** The camera pulls back to the whole pattern. */
    val overviewMicros: Long = finaleMicros - if (totalMicros == 10_000_000L) 1_000_000L else 2_500_000L

    val moments: List<YearMapMoment>
    /** When each country of the year lights up. */
    val reveals: Map<String, Long>
    /** Countries that return later in the year, with the time of their quiet pulse. */
    val pulses: Map<String, Long>

    init {
        val visited = film.visited
        val slots = when { visited.isEmpty() -> 0; totalMicros == 20_000_000L -> 4; else -> 3 }
        val chosen = choose(visited, slots, anchor)
        val window = overviewMicros - openMicros
        val length = if (chosen.isEmpty()) 0L else window / chosen.size
        val moments = ArrayList<YearMapMoment>()
        val reveals = LinkedHashMap<String, Long>()
        // The map order of the film is the order of the list, so the figure always counts in the order of the calendar.
        var from = 0
        chosen.forEachIndexed { i, country ->
            val start = openMicros + length * i
            val end = if (i == chosen.lastIndex) overviewMicros else start + length
            val settled = start + CAMERA
            val at = visited.indexOf(country)
            // Countries between two stops light up while the camera passes the wider region.
            spread(visited.subList(from, at), start + 100_000L, settled - 250_000L, reveals)
            reveals[country.key] = settled - 150_000L
            moments += YearMapMoment(country, start, end, settled)
            from = at + 1
        }
        spread(visited.subList(from, visited.size), overviewMicros + 300_000L, finaleMicros - 300_000L - FILL, reveals)
        this.moments = moments
        this.reveals = reveals
        // A second stay glows once after everything that came before it has been shown.
        val returning = visited.filter { it.againIn != null }.sortedWith(compareBy({ it.againIn }, { it.key })).take(3)
        pulses = returning.mapIndexed { i, c -> c.key to overviewMicros + 1_000_000L + i * 350_000L }.toMap()
            .filterValues { it < finaleMicros - 300_000L }
    }

    fun momentAt(micros: Long): YearMapMoment? = moments.lastOrNull { micros >= it.startMicros && micros < it.endMicros }

    /** How much of [key] is filled, 0 to 1. Linear; the painter shapes it. */
    fun fill(key: String, micros: Long): Float = reveals[key]?.let { ((micros - it).toFloat() / FILL).coerceIn(0f, 1f) } ?: 0f

    /** The running figure: a country counts once its colour has arrived. */
    fun countAt(micros: Long): Int = if (film.figuresOnly) ((micros - openMicros).toDouble() / (overviewMicros - openMicros)).coerceIn(0.0, 1.0).let { (it * film.inYear + 1e-9).toInt() }
        else reveals.values.count { micros >= it + FILL }

    fun frames(fps: Int): Int = (totalMicros * fps / 1_000_000L).toInt()
    /** The last frame lies one step before the end, which is the first frame again: a loop shows no frame twice. */
    fun microsAt(frame: Int, fps: Int = FPS): Long = frame.toLong() * 1_000_000L / fps

    private fun spread(items: List<YearMapCountry>, from: Long, to: Long, into: MutableMap<String, Long>) {
        items.forEachIndexed { i, c -> into[c.key] = if (items.size == 1) (from + to) / 2 else from + (to - from) * i / (items.size - 1) }
    }

    /** The first country, the milestone, then first visits that lie far from the stops chosen so far. Ties follow the calendar. */
    private fun choose(visited: List<YearMapCountry>, slots: Int, anchor: (String) -> Pair<Double, Double>?): List<YearMapCountry> {
        if (slots == 0) return emptyList()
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
    }
}
