package io.tripventory.shared.domain.timeline

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10

/** A town the film may name. [id] is a catalogue identity with translated names, or the name itself. */
class TimelineTown(val id: String, val lat: Double, val lon: Double, val people: Int)

/** Towns of the whole world, thinned so that a name stands for its surroundings. Only for words in the film: nothing is counted with it. */
class TimelineTowns(val all: List<TimelineTown>) {
    private val cells = all.groupBy { cell(floor(it.lat).toInt(), floor(it.lon).toInt()) }

    /** The town people would name for a position: a large one a little farther away wins over the village next door. */
    fun near(lat: Double, lon: Double, km: Double = 40.0): TimelineTown? {
        val rows = km / 110
        val columns = (km / (111 * cos(lat * PI / 180).coerceAtLeast(.05))).coerceAtMost(20.0)
        var best: TimelineTown? = null; var score = -1e9
        for (y in floor(lat - rows).toInt()..floor(lat + rows).toInt()) for (x in floor(lon - columns).toInt()..floor(lon + columns).toInt()) cells[cell(y, x)]?.forEach { t ->
            val d = TimelineGeo.meters(lat, lon, t.lat, t.lon) / 1000
            val s = log10(t.people + 1.0) - d / 24
            if (d <= km && s > score) { best = t; score = s }
        }
        return best
    }

    companion object {
        private fun cell(y: Int, x: Int) = (y + 91) * 400 + (x + 180).mod(360)
        /** `id lat lon people` per line, tab separated. */
        fun parse(text: String) = TimelineTowns(text.lineSequence().filter { it.isNotBlank() && it[0] != '#' }.map { line ->
            val f = line.split('\t'); TimelineTown(f[0], f[1].toDouble(), f[2].toDouble(), f[3].toInt())
        }.toList())
    }
}
