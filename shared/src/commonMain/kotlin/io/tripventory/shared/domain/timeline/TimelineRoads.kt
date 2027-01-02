package io.tripventory.shared.domain.timeline

import kotlin.math.floor
import kotlin.math.max

/** A side road: it lights up from its crossing [from] when the traveller has gone that share of the way, and is whole at [to]. */
class TimelineSide(val from: Double, val to: Double, val points: List<TimelineVector>)

/**
 * Days of driving around one place pass the same roads again and again. In a second of film that is only a twitching car. So
 * every road is drawn once: the traveller takes the way to the farthest place and on to the end, and the other roads light up
 * from the crossings on the way. All of it is ground that was really driven, and the kilometres stay those of the whole.
 */
internal object TimelineRoads {
    class Roads(val points: List<TimelineVector>, val epochs: LongArray, val sides: List<TimelineSide>)

    /** Null when the way is a plain one already. [near] is the distance at which two roads are the same road. */
    fun of(points: List<TimelineVector>, epochs: LongArray, near: Double): Roads? {
        // Crossings and the pieces between them.
        val nodes = ArrayList<TimelineVector>(); val order = ArrayList<Int>(); val links = ArrayList<MutableSet<Int>>()
        val cells = HashMap<Triple<Int, Int, Int>, MutableList<Int>>()
        fun cell(v: TimelineVector) = Triple(floor(v.x / near).toInt(), floor(v.y / near).toInt(), floor(v.z / near).toInt())
        fun link(a: Int, b: Int) { if (a != b) { links[a] += b; links[b] += a } }
        fun add(v: TimelineVector, at: Int): Int { nodes += v; order += at; links += linkedSetOf<Int>(); cells.getOrPut(cell(v)) { ArrayList() } += nodes.lastIndex; return nodes.lastIndex }
        var here = add(points[0], 0); var fresh = 0.0; var walked = 0.0
        for (i in 1 until points.size) {
            val p = points[i]; val step = (p - nodes[here]).length
            if (step < near * .3 && i < points.lastIndex) continue
            walked += step
            val (x, y, z) = cell(p); var best = -1; var d = near
            for (a in x - 1..x + 1) for (b in y - 1..y + 1) for (c in z - 1..z + 1) cells[Triple(a, b, c)]?.forEach { k ->
                // The road just left behind is close, but it is not met again.
                if (k != here && k <= nodes.lastIndex - (if (fresh > 0) (3 * near / max(1e-12, near * .3)).toInt() else 0)) (nodes[k] - p).length.let { if (it < d) { d = it; best = k } }
            }
            if (best >= 0) { link(here, best); here = best; fresh = 0.0 } else if (fresh > 0 || step >= near * .3) { val k = add(p, i); link(here, k); here = k; fresh += step }
        }
        val end = here
        // Shortest ways from some crossings to all. A road taken already counts more, so a round trip stays round.
        fun ways(starts: Map<Int, Double>, taken: Set<Long> = emptySet()): Pair<DoubleArray, IntArray> {
            val far = DoubleArray(nodes.size) { starts[it] ?: Double.MAX_VALUE }; val back = IntArray(nodes.size) { -1 }; val done = BooleanArray(nodes.size)
            while (true) {
                var a = -1; for (k in nodes.indices) if (!done[k] && far[k] < Double.MAX_VALUE && (a < 0 || far[k] < far[a])) a = k
                if (a < 0) return far to back
                done[a] = true
                for (b in links[a]) { val v = far[a] + (nodes[b] - nodes[a]).length * (if (pair(a, b) in taken) 3 else 1); if (v < far[b]) { far[b] = v; back[b] = a } }
            }
        }
        fun trace(back: IntArray, to: Int): List<Int> { val out = ArrayList<Int>(); var k = to; while (k >= 0) { out += k; k = back[k] }; return out.asReversed() }
        val (a, toAny) = ways(mapOf(0 to 0.0)); val (b, _) = ways(mapOf(end to 0.0))
        val top = nodes.indices.maxBy { a[it] + b[it] }
        val out = trace(toAny, top)
        val taken = HashSet<Long>(); out.zipWithNext { p, q -> taken += pair(p, q) }
        val main = out + trace(ways(mapOf(top to 0.0), taken).second, end).drop(1)
        main.zipWithNext { p, q -> taken += pair(p, q) }
        val reach = DoubleArray(main.size); for (i in 1 until main.size) reach[i] = reach[i - 1] + (nodes[main[i]] - nodes[main[i - 1]]).length
        if (main.size < 3 || walked < reach.last() * 1.3) return null
        val first = HashMap<Int, Double>(); main.forEachIndexed { i, k -> first.getOrPut(k) { reach[i] } }
        val (passed, _) = ways(first)
        // Whole side roads, each from the crossing that is passed first.
        val sides = ArrayList<TimelineSide>()
        for (root in nodes.indices.sortedBy { passed[it] }) for (next in links[root].sortedBy { passed[it] }) {
            if (!taken.add(pair(root, next))) continue
            val road = arrayListOf(root, next)
            while (true) { val k = road.last(); if (k in first) break; val on = links[k].filter { pair(k, it) !in taken }.minByOrNull { passed[it] } ?: break; taken += pair(k, on); road += on }
            var long = 0.0; road.zipWithNext { p, q -> long += (nodes[q] - nodes[p]).length }
            val from = (passed[root] / reach.last()).coerceIn(0.0, .8)
            sides += TimelineSide(from, min1(from + max(.12, long / reach.last())), soft(road.map(nodes::get)))
        }
        val times = LongArray(main.size) { epochs[0] + ((epochs.last() - epochs[0]) * (reach[it] / reach.last())).toLong() }
        return Roads(soft(main.map(nodes::get)), times, sides)
    }

    private fun min1(v: Double) = if (v > 1) 1.0 else v
    private fun pair(a: Int, b: Int) = if (a < b) a * 100_000L + b else b * 100_000L + a

    /** Rounds off the small steps where one road goes over into another. The ends stay. */
    private fun soft(p: List<TimelineVector>): List<TimelineVector> = p.indices.map { i ->
        val r = minOf(3, i, p.lastIndex - i); var v = p[i] * 1.0; for (j in 1..r) v = v + (p[i - j] + p[i + j]) * (1 - j / 4.0); v.unit()
    }
}
