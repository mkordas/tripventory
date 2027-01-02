package io.tripventory.shared.domain.timeline

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A point over the earth, which is the unit sphere, with z through the north pole. */
data class TimelineVector(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: TimelineVector) = TimelineVector(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: TimelineVector) = TimelineVector(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = TimelineVector(x * k, y * k, z * k)
    infix fun dot(o: TimelineVector) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: TimelineVector) = TimelineVector(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length: Double get() = sqrt(this dot this)
    fun unit(): TimelineVector = length.let { if (it < 1e-12) this else this * (1 / it) }
    companion object {
        fun of(lat: Double, lon: Double): TimelineVector { val a = lat * PI / 180; val o = lon * PI / 180; return TimelineVector(cos(a) * cos(o), cos(a) * sin(o), sin(a)) }
    }
}

/** One way in space and time. [start] and [end] are frames of the journey, not whole numbers. */
class TimelineSpan(val trip: Int, val mode: TimelineMode?, val points: List<TimelineVector>, val epochs: LongArray, val km: Double, internal val center: TimelineVector, internal val size: Double, internal val minor: Boolean, val sides: List<TimelineSide> = emptyList()) {
    /** Frames at the end in which the light stands at a place worth seeing. */
    internal var rest = 0.0
    /** Frames at the start in which the eye goes down before the ride begins. */
    internal var wait = 0.0
    /** The eye goes down to the ground here. */
    internal var chosen = false
    var start = 0.0; internal set
    var end = 0.0; internal set
    val plane: Boolean get() = mode == TimelineMode.FLIGHT
    /** A flight leaves and lands slowly. Roads go on into each other, so they keep their pace. */
    internal fun eased(u: Double) = if (plane) u * .2 + u * u * (3 - 2 * u) * .8 else u
    private val reach = DoubleArray(points.size).also { r -> for (i in 1 until r.size) r[i] = r[i - 1] + (points[i] - points[i - 1]).length }
    val length: Double get() = reach.last()
    /** The last point passed after the share [u] of the way. */
    fun passed(u: Double): Int { val s = u * length; var a = 0; var b = reach.lastIndex; while (a < b) { val m = (a + b + 1) ushr 1; if (reach[m] <= s) a = m else b = m - 1 }; return a }
    private inline fun <T> between(u: Double, take: (Int, Double) -> T): T { val i = min(passed(u), max(0, points.size - 2)); val d = if (points.size < 2) 0.0 else reach[i + 1] - reach[i]; return take(i, if (d <= 0) 0.0 else ((u * length - reach[i]) / d).coerceIn(0.0, 1.0)) }
    fun at(u: Double): TimelineVector = between(u) { i, k -> if (points.size < 2) points[0] else points[i] + (points[i + 1] - points[i]) * k }
    fun epoch(u: Double): Long = between(u) { i, k -> if (points.size < 2) epochs[0] else epochs[i] + ((epochs[i + 1] - epochs[i]) * k).toLong() }
}

/** Words over a part of the journey: countries, or a town when the person stayed in their own country. */
data class TimelineTitle(val from: Int, val to: Int, val lands: List<String>, val town: String?)
data class TimelineLabel(val from: Int, val to: Int, val town: String, val at: TimelineVector)
/** What carries the light between two frames. Without a [mode] the light goes alone: nobody can see a vehicle that is gone in a blink. */
data class TimelineCarrier(val from: Int, val to: Int, val mode: TimelineMode?, val km: Double)

/**
 * The film, frame by frame: a promise, the line running back to its beginning, the whole year, and how far it was. The preview,
 * the covers, the transcript and the encoder all follow this one value; [revision] names it, and a file made from another
 * revision is not handed over.
 */
class TimelinePlan(
    val length: TimelineLength, val year: Int, val journey: TimelineJourney, val spans: List<TimelineSpan>, val run: Int,
    val titles: List<TimelineTitle>, val labels: List<TimelineLabel>, val carriers: List<TimelineCarrier>,
    private val looks: List<TimelineVector>, private val heights: DoubleArray,
) {
    val frames: Int get() = HOOK + REWIND + run + FINALE + END
    /** Pictures of the finished film: [TimelineLength.PICTURES] for every frame of the plan. */
    val pictures: Int get() = frames * TimelineLength.PICTURES
    val seconds: Int get() = (frames + TimelineLength.FPS / 2) / TimelineLength.FPS
    val finale: Int get() = HOOK + REWIND + run
    val end: Int get() = finale + FINALE
    val km: Double = spans.sumOf { it.km }
    private val before = DoubleArray(spans.size + 1).also { for (i in spans.indices) it[i + 1] = it[i] + spans[i].km }
    val laps: Double get() = km / AROUND
    /** The line is long enough to end at the Moon. Nothing is shown of a Moon that was not reached. */
    val moon: Boolean get() = km >= MOON

    /** The span and the share of it at [frame] of the journey. */
    fun at(frame: Double): Pair<Int, Double> {
        val f = frame.coerceIn(0.0, spans.last().end - 1e-6)
        var a = 0; var b = spans.lastIndex
        while (a < b) { val m = (a + b) ushr 1; if (spans[m].end > f) b = m else a = m + 1 }
        return a to spans[a].eased(((f - spans[a].start - spans[a].wait) / max(1e-6, spans[a].end - spans[a].rest - spans[a].wait - spans[a].start)).coerceIn(0.0, 1.0))
    }
    fun tip(frame: Double): TimelineVector = at(frame).let { (i, u) -> spans[i].at(u) }
    fun kilometres(frame: Double): Double = at(frame).let { (i, u) -> before[i] + u * spans[i].km }
    fun month(frame: Double): Int = at(frame).let { (i, u) -> TimelineMoment.monthAt(spans[i].epoch(u) + (journey.trips[spans[i].trip].start.offset ?: 0)) }
    fun look(frame: Double): TimelineVector { val f = frame.coerceIn(0.0, looks.lastIndex.toDouble()); val k = min(f.toInt(), looks.size - 2); return (looks[k] * (1 - (f - k)) + looks[k + 1] * (f - k)).unit() }
    /** Height of the eye over the ground in radii of the earth. */
    fun height(frame: Double): Double { val f = frame.coerceIn(0.0, heights.lastIndex.toDouble()); val k = min(f.toInt(), heights.size - 2); return heights[k] * (1 - (f - k)) + heights[k + 1] * (f - k) }
    /** The ride is over and only the eye moves on. */
    fun arrived(frame: Double): Boolean = spans[at(frame).first].let { !it.plane && it.rest > 0 && frame > it.end - it.rest }
    fun carrier(frame: Double): TimelineCarrier = carriers.last { it.from <= frame || it === carriers.first() }
    /** Opening, every journey and the two last pictures, for the bar under the preview. */
    val chapters: List<Int> by lazy { listOf(HOOK + REWIND) + spans.indices.filter { it > 0 && spans[it].trip != spans[it - 1].trip && !journey.trips[spans[it].trip].often }.map { HOOK + REWIND + spans[it].start.toInt() } + finale }

    val revision: String by lazy {
        // FNV-1a over everything that can be seen.
        var h = -0x340d631b7bdddcdbL
        fun mix(v: Long) { h = (h xor v) * 0x100000001b3L }
        "$length$year$run$titles$labels$carriers".forEach { mix(it.code.toLong()) }
        spans.forEach { s -> mix(s.start.toRawBits()); mix(s.km.toRawBits()); s.points.forEach { mix(it.x.toRawBits()); mix(it.y.toRawBits()) }; s.sides.forEach { side -> side.points.forEach { mix(it.x.toRawBits()); mix(it.y.toRawBits()) } } }
        h.toULong().toString(16)
    }

    companion object {
        const val HOOK = 54
        const val REWIND = 24
        const val FINALE = 78
        const val END = 60
        const val AROUND = 40_075.0
        const val MOON = 384_400.0
    }
}

/** Times the line and moves the eye. The same journeys and the same length always give the same frames. */
object TimelinePlanner {
    private const val FPS = TimelineLength.FPS
    private const val EARTH = 6_371.0
    private const val NAME = 12
    private const val SEEN = 18
    /** Heights are in radii of the earth: a picture about 75 km wide. */
    private const val LOW = .019
    private const val DIVE = .24
    private const val PACE = 30.0

    fun plan(journey: TimelineJourney, length: TimelineLength): TimelinePlan? {
        val year = journey.year ?: return null
        // Reject a malformed journey as a whole rather than index mismatched
        // epochs or fabricate a connection across a discarded way.
        if (journey.trips.any { t -> t.ways.any { !TimelineRoutePrivacy.wellFormed(it) } }) return null
        val trips = journey.trips.filter { t -> t.ways.isNotEmpty() }
        if (trips.isEmpty()) return null
        val kept = TimelineJourney(year, journey.all, trips, journey.preserveRouteGeometry)
        val weights = ArrayList<Double>()
        val spans = trips.flatMapIndexed { n, trip -> spans(n, trip, weights, journey.preserveRouteGeometry) }
        val room = length.frames - TimelinePlan.HOOK - TimelinePlan.REWIND - TimelinePlan.FINALE - TimelinePlan.END
        val seconds = shares(trips, spans, weights, room / FPS.toDouble(), length)
        val run = min(room.toDouble(), seconds.sum() * FPS).toInt()
        val scale = run / seconds.sum()
        var at = 0.0
        val times = times(spans, weights, DoubleArray(trips.size) { seconds[it] * scale })
        spans.forEachIndexed { i, s -> s.start = at; at += times[i]; s.end = at }
        val draft = TimelinePlan(length, year, kept, spans, run, emptyList(), emptyList(), emptyList(), listOf(spans[0].points[0], spans[0].points[0]), doubleArrayOf(1.0, 1.0))
        val (looks, heights) = camera(draft)
        return TimelinePlan(length, year, kept, spans, run, titles(draft), labels(draft), carriers(draft), looks, heights)
    }

    /** A flight, or a long way of which nobody knows how it was travelled: it is not a part of the roads at its end. */
    private fun alone(mode: TimelineMode?, km: Double) = mode == TimelineMode.FLIGHT || mode == null && km > 300

    /** Points of a trip in space. A flight rises over the earth, the more the longer it is. */
    private fun spans(n: Int, trip: TimelineTrip, weights: MutableList<Double>, preserveRouteGeometry: Boolean): List<TimelineSpan> {
        val chunks = ArrayList<MutableList<TimelineWay>>()
        for (w in trip.ways) { val last = chunks.lastOrNull(); if (last != null && !alone(w.mode, w.km) && !alone(last[0].mode, last[0].km)) last += w else chunks += mutableListOf(w) }
        val first = trip.ways.first().let { TimelineVector.of(it.lats[0], it.lons[0]) }
        val out = ArrayList<TimelineSpan>(); val own = ArrayList<Double>()
        for (chunk in chunks) {
            val km = chunk.sumOf { it.km }.coerceAtLeast(1e-3)
            val plane = chunk[0].mode == TimelineMode.FLIGHT
            val minor = !plane && km < 70 && chunks.size > 1
            val all = chunk.flatMap { w -> w.lats.indices.map { TimelineVector.of(w.lats[it], w.lons[it]) } }
            val center = (TimelineVector(all.minOf { it.x }, all.minOf { it.y }, all.minOf { it.z }) + TimelineVector(all.maxOf { it.x }, all.maxOf { it.y }, all.maxOf { it.z })).unit()
            val away = acos((center dot first).coerceIn(-1.0, 1.0)) * EARTH
            // Far from home the road gets more time than at home, and the flight there a little less.
            val weight = if (minor) .35 else if (plane) (if (km > 500) km.pow(.3) * .9 else km.pow(.33)) else km.pow(.41) * (1 + away / 4_200)
            val size = if (plane) km / EARTH else 2 * all.maxOf { (it - center).length }
            for (w in chunk) {
                val (points, epochs) = when {
                    plane -> arc(w, km)
                    preserveRouteGeometry -> w.lats.indices.map { TimelineVector.of(w.lats[it], w.lons[it]) } to w.epochs
                    else -> road(w, size)
                }
                val roads = if (plane || preserveRouteGeometry || size <= 0) null else TimelineRoads.of(points, epochs, size * .022)
                out += TimelineSpan(n, w.mode, roads?.points ?: points, roads?.epochs ?: epochs, w.km, center, size, minor, roads?.sides.orEmpty()); own += max(1e-6, weight * w.km / km)
            }
        }
        val total = own.sum(); val f = total.pow(.6) / total
        own.forEach { weights += it * f }
        return out
    }

    /**
     * A road without the shaking of the positions: what is smaller than about a hundredth of the picture is rounded off, so the
     * line is calm and whoever drives on it turns like a vehicle. Both ends stay where they are.
     */
    private fun road(w: TimelineWay, size: Double): Pair<List<TimelineVector>, LongArray> {
        val raw = w.lats.indices.map { TimelineVector.of(w.lats[it], w.lons[it]) }
        if (raw.size < 3) return raw to w.epochs
        val reach = DoubleArray(raw.size); for (i in 1 until raw.size) reach[i] = reach[i - 1] + (raw[i] - raw[i - 1]).length
        val sigma = max(size * .02, 1e-5)
        val n = (reach.last() / sigma * 2).toInt().coerceIn(2, 900)
        var k = 0
        val even = ArrayList<TimelineVector>(n + 1); val epochs = LongArray(n + 1)
        for (i in 0..n) {
            val s = reach.last() * i / n
            while (k < raw.size - 2 && reach[k + 1] < s) k++
            val t = ((s - reach[k]) / max(1e-15, reach[k + 1] - reach[k])).coerceIn(0.0, 1.0)
            even += raw[k] + (raw[k + 1] - raw[k]) * t; epochs[i] = w.epochs[k] + ((w.epochs[k + 1] - w.epochs[k]) * t).toLong()
        }
        // Beyond an end the road goes on as its own mirror, which holds the end in its place.
        fun out(i: Int): TimelineVector = if (i < 0) even[0] * 2.0 - even[min(n, -i)] else if (i > n) even[n] * 2.0 - even[max(0, 2 * n - i)] else even[i]
        val soft = (0..n).map { i -> var v = TimelineVector(0.0, 0.0, 0.0); for (j in -5..5) v += out(i + j) * exp(-j * j / 8.0); v.unit() }
        return soft to epochs
    }

    private fun arc(w: TimelineWay, km: Double): Pair<List<TimelineVector>, LongArray> {
        val a = TimelineVector.of(w.lats[0], w.lons[0]); val b = TimelineVector.of(w.lats.last(), w.lons.last())
        // Use the same well-conditioned angle as the privacy certificate. acos
        // can round a permitted near-antipodal arc to PI; dividing by its sine
        // then produces a path far from the certified sphere.
        val cross = a cross b
        val angle = atan2(cross.length, a dot b)
        val tangent = if (cross.length >= 1e-12) (cross.unit() cross a).unit() else null
        val n = max(28, (km / 90).toInt()); val lift = min(.16, .008 + km / 9_000 * .11)
        return (0 until n).map { i ->
            val t = i / (n - 1.0)
            when (i) {
                0 -> a
                n - 1 -> b
                else -> {
                    // The unit tangent follows the certified minor great-circle arc.
                    // Coincident endpoints use a normalized local chord, avoiding a zero normal.
                    val point = if (tangent != null) a * cos(t * angle) + tangent * sin(t * angle)
                        else a * (1 - t) + b * t
                    point.unit() * (1 + lift * (4 * t * (1 - t)).pow(.8))
                }
            }
        } to
            LongArray(n) { w.epochs[0] + ((w.epochs.last() - w.epochs[0]) * (it / (n - 1.0))).toLong() }
    }

    /** Seconds of every trip: a blink for the usual ones, a moment for those nearby, and the rest for what is far and rare. */
    private fun shares(trips: List<TimelineTrip>, spans: List<TimelineSpan>, weights: List<Double>, room: Double, length: TimelineLength): DoubleArray {
        val long = length == TimelineLength.LONG
        val sums = DoubleArray(trips.size).also { s -> spans.forEachIndexed { i, span -> s[span.trip] += weights[i] } }
        fun wide(t: TimelineTrip) = t.flown || t.reachKm > 600
        val out = DoubleArray(trips.size) { i -> val t = trips[i]; if (t.often && !wide(t)) .2 * (if (long) 1.15 else 1.0) else if (!wide(t)) (.55 + .4 * min(1.0, t.reachKm / 600)) * (if (long) 1.25 else 1.0) else 0.0 }
        val far = trips.indices.filter { wide(trips[it]) }
        val near = out.sum()
        // Very many short trips become shorter together before they push the far ones out.
        val most = if (far.isEmpty()) room else room * .5
        if (near > most) for (i in out.indices) out[i] *= most / near
        val left = room - out.sum()
        val base = min(if (long) 1.5 else 1.0, left / max(1, far.size) * .6); val top = if (long) 15.0 else 11.0
        val want = DoubleArray(trips.size) { if (wide(trips[it])) sums[it] * (.6 + min(1.2, trips[it].reachKm / 6_000)) else 0.0 }
        var open = far; var free = left - base * far.size
        far.forEach { out[it] = base }
        // No trip lasts longer than it can hold the eye; what it gives back goes to the others.
        repeat(4) {
            val sum = open.sumOf { want[it] }; if (sum <= 0 || free <= 1e-6) return@repeat
            val give = free; free = 0.0
            for (i in open) { val v = out[i] + give * want[i] / sum; out[i] = min(v, top); free += v - out[i] }
            open = open.filter { out[it] < top }
        }
        // Only short trips: each may take a little longer, but the film does not pretend to be a full minute.
        if (far.isEmpty() && near < room) { val k = min(2.6, room / near); for (i in out.indices) out[i] *= k }
        return out
    }

    /** Rides over the ground without a flight between them, and every flight on its own. */
    private fun legs(spans: List<TimelineSpan>, own: List<Int>): List<List<Int>> = buildList<MutableList<Int>> {
        for (i in own) { val last = lastOrNull(); if (last != null && !spans[i].let { alone(it.mode, it.km) } && !spans[last[0]].let { alone(it.mode, it.km) }) last += i else add(mutableListOf(i)) }
    }

    /**
     * Frames of every span. Each far journey has one place, or a few when there is time, to which the eye goes down: there the
     * film stays longest. The way there can be followed, the way back is short, and the drive to the airport at home is a blink.
     */
    private fun times(spans: List<TimelineSpan>, weights: List<Double>, frames: DoubleArray): DoubleArray {
        val out = DoubleArray(spans.size)
        for ((trip, own) in spans.indices.groupBy { spans[it].trip }) {
            val all = frames[trip]; val home = spans[own[0]].points[0]; val legs = legs(spans, own)
            fun away(v: TimelineVector) = (v.unit() - home).length * EARTH
            fun km(leg: List<Int>) = leg.sumOf { spans[it].km }
            val far = own.any { spans[it].plane }
            // A place is a ride far from home, or the end of a flight with no ride after it.
            val places = if (!far) emptyList() else legs.indices.filter { l ->
                val leg = legs[l]
                if (spans[leg[0]].plane) l < legs.lastIndex && spans[legs[l + 1][0]].plane && away(spans[leg[0]].points.last()) > 300 else spans[leg[0]].mode != null && away(spans[leg[0]].center) > 300 && km(leg) > 12
            }.sortedByDescending { l -> val leg = legs[l]; if (spans[leg[0]].plane) away(spans[leg[0]].points.last()) * 4 else away(spans[leg[0]].center) * km(leg).pow(.45) }.take((all / 95).toInt().coerceIn(1, 4))
            val turn = places.maxOrNull() ?: legs.size
            val least = HashMap<Int, Double>(); val weight = HashMap<Int, Double>()
            legs.forEachIndexed { l, leg ->
                val chosen = l in places; val back = l > turn
                for (i in leg) {
                    val s = spans[i]; val share = if (s.plane) 1.0 else s.length / max(1e-12, leg.sumOf { spans[it].length })
                    s.chosen = chosen; s.rest = 0.0; s.wait = 0.0
                    least[i] = if (s.plane) (if (back) 7.0 else if (s.km > 1_000) 12.0 else 9.0) + (if (chosen) 14.0 else 0.0) else if (chosen) 34 * share + (if (i == leg[0]) 15 else 0) else if (away(s.center) < 300 && far) 4 * share else if (km(leg) > 150) 6 * share else 0.0
                    weight[i] = (if (s.plane) weights[i] else leg.sumOf { weights[it] } * share).coerceAtLeast(1e-9) * (if (chosen) 6.0 else if (back) .5 else if (far && !s.plane) .35 else 1.0)
                }
            }
            // The first train and the first ferry are seen as such.
            for (mode in listOf(TimelineMode.TRAIN, TimelineMode.FERRY)) own.filter { spans[it].mode == mode && spans[it].km > 15 }.maxByOrNull { spans[it].km }?.let { least[it] = max(least.getValue(it), SEEN + 1.0) }
            val k = min(1.0, all * .92 / max(1e-9, least.values.sum()))
            val fixed = hashSetOf<Int>()
            while (true) {
                val rest = all - fixed.sumOf { least.getValue(it) * k }; val sum = own.filter { it !in fixed }.sumOf { weight.getValue(it) }
                for (i in own) out[i] = if (i in fixed) least.getValue(i) * k else rest * weight.getValue(i) / sum
                if (!fixed.addAll(own.filter { it !in fixed && out[it] < least.getValue(it) * k - 1e-9 })) break
            }
            for (i in own) if (spans[i].plane && spans[i].chosen) spans[i].rest = min(14.0, out[i] * .5)
            for (l in places) legs[l].first().let { if (!spans[it].plane) spans[it].wait = min(13.0, out[it] * .6) }
            for (l in places) legs[l].last().let { if (!spans[it].plane) spans[it].rest = min(5.0, out[it] * .2) }
        }
        return out
    }

    /**
     * The eye rises over a flight and goes down to the ground where the journey was. It never moves up or down faster than
     * [DIVE], so in a short journey it does not come as low as in a long one, but it is always calm.
     */
    private fun camera(plan: TimelinePlan): Pair<List<TimelineVector>, DoubleArray> {
        val n = plan.run + 2
        val homes = HashMap<Int, TimelineVector>()
        fun home(trip: Int) = homes.getOrPut(trip) { plan.spans.first { it.trip == trip }.points[0] }
        val looks = Array(n) { TimelineVector(0.0, 0.0, 0.0) }; val logs = DoubleArray(n) { Double.NaN }; val tips = Array(n) { looks[0] }
        for (f in 0 until n) {
            val (i, u) = plan.at(f.toDouble()); val s = plan.spans[i]; val z = s.at(u).unit(); tips[f] = z
            val trip = plan.journey.trips[s.trip]
            when {
                // Around home the eye stands still over all those short ways instead of jumping after each of them.
                !trip.flown && trip.reachKm < 600 -> { looks[f] = home(s.trip) * .5 + s.center * .5; if (!trip.often) logs[f] = ln(max(.085, 1.1 * s.size)) }
                s.plane -> { looks[f] = z * .6 + s.center * .4; if (u > .999 && s.chosen) { looks[f] = z; logs[f] = ln(LOW) } else if (u in .3..7e-1) logs[f] = ln((.1 + .85 * s.size).coerceIn(LOW, 1.9)) }
                s.chosen || !trip.flown -> { looks[f] = z * .3 + s.center * .7; logs[f] = ln((2.0 * s.size).coerceIn(LOW, 1.2)) }
                else -> looks[f] = z * .5 + s.center * .5
            }
        }
        // Where nothing asks for a height, it goes evenly from the one before to the one after.
        var k = 0
        while (k < n) {
            if (!logs[k].isNaN()) { k++; continue }
            var e = k; while (e < n && logs[e].isNaN()) e++
            val a = if (k > 0) logs[k - 1] else if (e < n) logs[e] else ln(.5); val b = if (e < n) logs[e] else a
            for (j in k until e) logs[j] = a + (b - a) * (j - k + 1) / (e - k + 1)
            k = e
        }
        fun smooth(x: DoubleArray, sigma: Int): DoubleArray {
            val r = sigma * 3; val w = DoubleArray(2 * r + 1) { exp(-.5 * ((it - r) / sigma.toDouble()).pow(2)) }; val sum = w.sum()
            return DoubleArray(x.size) { f -> var v = 0.0; for (j in w.indices) v += w[j] * x[(f + j - r).coerceIn(0, x.lastIndex)]; v / sum }
        }
        fun slow(x: DoubleArray) { for (f in 1 until n) x[f] = max(x[f], x[f - 1] - DIVE); for (f in n - 2 downTo 0) x[f] = max(x[f], x[f + 1] - DIVE) }
        val xs = smooth(DoubleArray(n) { looks[it].x }, 4); val ys = smooth(DoubleArray(n) { looks[it].y }, 4); val zs = smooth(DoubleArray(n) { looks[it].z }, 4)
        val way = List(n) { TimelineVector(xs[it], ys[it], zs[it]).unit() }
        // High enough to keep the light in the picture, and higher where the eye has to move fast.
        for (f in 0 until n) {
            val step = if (f == 0) 0.0 else (way[f] - way[f - 1]).length
            logs[f] = max(logs[f], ln(max(1e-4, max(min(3.7 * (tips[f] - way[f]).length, 2.9), min(PACE * step, 2.9)))))
        }
        slow(logs)
        val calm = smooth(logs, 4)
        return way to DoubleArray(n) { exp(calm[it]) }
    }

    private fun frames(plan: TimelinePlan, trip: Int): IntRange {
        val own = plan.spans.filter { it.trip == trip }
        return own.first().start.toInt()..max(own.first().start.toInt(), own.last().end.toInt() - 1)
    }

    private fun titles(plan: TimelinePlan): List<TimelineTitle> = buildList {
        plan.journey.trips.forEachIndexed { n, trip ->
            val frames = frames(plan, n); val from = frames.first; val to = frames.last + 1
            if (trip.often || to - from < NAME / 2) return@forEachIndexed
            if (trip.lands.size <= 3) { if (trip.lands.isNotEmpty() || trip.town != null) add(TimelineTitle(from, to, trip.lands.map { it.key }, trip.town.takeIf { trip.lands.isEmpty() })); return@forEachIndexed }
            // Many countries: each one stands while the line is in it or on its way there. Those too short to be read stand together.
            val order = trip.lands.sortedBy { it.until }
            val runs = ArrayList<TimelineTitle>()
            for (f in frames) {
                val now = plan.at(f.toDouble()).let { (i, u) -> plan.spans[i].epoch(u) }
                val key = (order.firstOrNull { it.until >= now } ?: order.last()).key
                val last = runs.lastOrNull()
                if (last != null && last.lands.single() == key) runs[runs.lastIndex] = last.copy(to = f + 1) else runs += TimelineTitle(f, f + 1, listOf(key), null)
            }
            while (runs.size > 1) {
                val k = runs.indices.minBy { runs[it].to - runs[it].from }
                if (runs[k].to - runs[k].from >= NAME) break
                val other = listOf(k - 1, k + 1).filter { it in runs.indices }.minBy { runs[it].lands.size * 1_000 + runs[it].to - runs[it].from }
                val a = runs[min(k, other)]; val b = runs[max(k, other)]
                runs[min(k, other)] = TimelineTitle(a.from, b.to, (a.lands + b.lands).sortedByDescending { l -> trip.lands.first { it.key == l }.minutes }.take(3).let { most -> (a.lands + b.lands).filter { it in most } }, null)
                runs.removeAt(max(k, other))
            }
            addAll(runs)
        }
    }

    private fun labels(plan: TimelinePlan): List<TimelineLabel> = plan.journey.trips.flatMapIndexed { n, trip ->
        if (trip.often) emptyList() else trip.stops.mapNotNull { stop ->
            val at = TimelineVector.of(stop.lat, stop.lon)
            val own = frames(plan, n); val best = own.minBy { (plan.tip(it.toDouble()).unit() - at).length }
            // It goes with its journey and never stands under the name of the next one.
            TimelineLabel(max(own.first, best - 3), min(max(own.first, best - 3) + FPS, max(own.last, best + 9)), stop.town, at).takeIf { (plan.tip(best.toDouble()).unit() - at).length < .012 }
        }
    }.sortedBy { it.from }

    private fun carriers(plan: TimelinePlan): List<TimelineCarrier> {
        val runs = ArrayList<TimelineCarrier>(); val trips = ArrayList<Int>()
        for (f in 0 until plan.run) {
            val s = plan.spans[plan.at(f.toDouble()).first]; val last = runs.lastOrNull()
            val mode = s.mode.takeIf { !plan.journey.trips[s.trip].often }
            if (last == null || trips.last() != s.trip || last.mode != mode || mode == TimelineMode.FLIGHT && abs(last.km - s.km) > 1) { runs += TimelineCarrier(f, f + 1, mode, s.km); trips += s.trip } else runs[runs.lastIndex] = last.copy(to = f + 1)
        }
        // A short change on the road stays with the longer ride beside it. Alone between two flights the light goes without a vehicle.
        while (true) {
            val k = runs.indices.filter { runs[it].mode != TimelineMode.FLIGHT && runs[it].to - runs[it].from < SEEN }.minByOrNull { runs[it].to - runs[it].from + if (neighbour(runs, trips, it) == null) 1_000 else 0 } ?: break
            val other = neighbour(runs, trips, k) ?: break
            runs[other] = runs[other].copy(from = min(runs[other].from, runs[k].from), to = max(runs[other].to, runs[k].to)); runs.removeAt(k); trips.removeAt(k)
        }
        return runs.map { if (it.mode != TimelineMode.FLIGHT && it.to - it.from < SEEN) it.copy(mode = null) else it }
    }

    private fun neighbour(runs: List<TimelineCarrier>, trips: List<Int>, k: Int): Int? =
        listOf(k - 1, k + 1).filter { it in runs.indices && trips[it] == trips[k] && runs[it].mode != TimelineMode.FLIGHT }.maxByOrNull { runs[it].to - runs[it].from }
}

/** The model that stands for a ride. Google does not tell the type of an aircraft, so its size only follows the distance. */
object TimelineCraft {
    fun of(mode: TimelineMode, km: Double): String = when (mode) {
        TimelineMode.FLIGHT -> when { km < 130 -> "dhc6"; km < 420 -> "atr72"; km < 1_500 -> "b737"; km < 3_600 -> "a320"; km < 5_500 -> "a330"; km < 9_000 -> "b787"; else -> "a350" }
        TimelineMode.CAR, TimelineMode.MOTORCYCLE -> "car"
        TimelineMode.BUS -> "bus"
        TimelineMode.TRAIN, TimelineMode.SUBWAY, TimelineMode.TRAM -> "train"
        TimelineMode.FERRY -> "ferry"
        TimelineMode.WALK, TimelineMode.RUN -> "walk"
        TimelineMode.SKI -> "ski"
        TimelineMode.BIKE -> "bike"
    }
}
