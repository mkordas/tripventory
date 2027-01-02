package io.tripventory.shared.domain.timeline

/** Movement classes of Google Timeline that the film can show. Anything else has no class: never a default plane. */
enum class TimelineMode(val google: Set<String>) {
    CAR(setOf("IN_PASSENGER_VEHICLE", "IN_VEHICLE", "DRIVING", "IN_TAXI", "IN_ROAD_VEHICLE", "IN_CAR")),
    WALK(setOf("WALKING", "ON_FOOT", "HIKING")),
    FLIGHT(setOf("FLYING", "IN_AIRPLANE")),
    BIKE(setOf("CYCLING", "ON_BICYCLE")),
    BUS(setOf("IN_BUS")),
    SKI(setOf("SKIING")),
    FERRY(setOf("IN_FERRY")),
    SUBWAY(setOf("IN_SUBWAY")),
    TRAIN(setOf("IN_TRAIN", "IN_RAIL_VEHICLE")),
    MOTORCYCLE(setOf("MOTORCYCLING")),
    TRAM(setOf("IN_TRAM")),
    RUN(setOf("RUNNING"));

    /** Seen only close to the ground: never drawn on the map of the world. */
    val local: Boolean get() = this in LOCAL

    companion object {
        private val LOCAL = setOf(WALK, BIKE, SKI, RUN, TRAM, SUBWAY)
        private val byName = entries.flatMap { mode -> mode.google.map { it to mode } }.toMap()
        fun of(name: String?): TimelineMode? = name?.uppercase()?.replace(' ', '_')?.let(byName::get)
    }
}

enum class TimelineReject { NO_TIME, BAD_TIME, NO_PLACE, BAD_PLACE, BACKWARDS, UNKNOWN, UNREADABLE, OVERSIZED }

/** A place Google recorded. [placeId] and [label] stay inside the analysis and are never shown or sent. */
data class TimelineVisitRecord(
    val start: TimelineMoment, val end: TimelineMoment, val lat: Double, val lon: Double,
    val placeId: String? = null, val label: String? = null, val name: String? = null,
    val probability: Double? = null, val level: Int = 0, val source: Int = 0,
)

data class TimelineMoveRecord(
    val start: TimelineMoment, val end: TimelineMoment,
    val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double,
    val mode: TimelineMode?, val probability: Double?, val source: Int = 0,
)

/** A trip Google remembered: only a hint for chapters, and its places are not counted again. */
data class TimelineTripHint(val start: TimelineMoment, val end: TimelineMoment)

/** Bound shared input before any packed source reference or large aggregate allocation. */
object TimelineInputLimits {
    const val MAX_FILES = 8 // packed sample source uses three bits
    const val MAX_SEMANTIC_RECORDS = 500_000
    const val MAX_STREAM_RECORDS = 12_500_000
    const val MAX_SAMPLES_PER_SECOND = 4096 // above ordinary multi-device sampling, protects sort allocation
}

/** Positions in primitive columns: a large export has hundreds of thousands of them. */
class TimelineSamples(capacity: Int = 1024) {
    var size = 0; private set
    private var epochs = LongArray(capacity)
    private var lats = IntArray(capacity)
    private var lons = IntArray(capacity)
    private var offsets = ShortArray(capacity)
    private var accuracies = ShortArray(capacity)

    fun epoch(i: Int) = epochs[i]
    fun lat(i: Int) = lats[i] / 1e7
    fun lon(i: Int) = lons[i] / 1e7
    fun offset(i: Int): Int? = offsets[i].takeIf { it != NONE }?.let { it * 60 }
    fun accuracy(i: Int): Int? = accuracies[i].takeIf { it >= 0 }?.toInt()
    fun moment(i: Int) = TimelineMoment(epochs[i], offset(i))

    fun add(at: TimelineMoment, lat: Double, lon: Double, accuracy: Double?) {
        if (size >= MAX) throw TimelineReadException(TimelineProblem.TOO_LARGE)
        if (size == epochs.size) {
            val n = minOf(MAX, (size * 2).coerceAtLeast(1))
            epochs = epochs.copyOf(n); lats = lats.copyOf(n); lons = lons.copyOf(n); offsets = offsets.copyOf(n); accuracies = accuracies.copyOf(n)
        }
        epochs[size] = at.epoch
        lats[size] = (lat * 1e7).toInt(); lons[size] = (lon * 1e7).toInt()
        offsets[size] = at.offset?.let { (it / 60).toShort() } ?: NONE
        accuracies[size] = accuracy?.takeIf { it >= 0 }?.coerceAtMost(30_000.0)?.toInt()?.toShort() ?: -1
        size++
    }

    /** All positions in one fixed order whatever file they came from, without exact repeats. */
    fun merged(others: List<TimelineSamples>): TimelineSamples {
        val all = listOf(this) + others
        if (all.size > TimelineInputLimits.MAX_FILES) throw TimelineReadException(TimelineProblem.TOO_LARGE)
        val total = all.sumOf { it.size }
        if (total > MAX) throw TimelineReadException(TimelineProblem.TOO_LARGE)
        val base = all.filter { it.size > 0 }.minOfOrNull { s -> (0 until s.size).minOf { s.epochs[it] } } ?: return TimelineSamples(1)
        // Time first; the position of a sample within its second is settled below, so the order of the files does not count.
        val order = LongArray(total)
        var n = 0
        all.forEachIndexed { f, s -> for (i in 0 until s.size) order[n++] = ((s.epochs[i] - base) shl 27) or (f.toLong() shl 24 and 0x7000000L) or i.toLong() }
        order.sort()
        val out = TimelineSamples(total.coerceAtLeast(1))
        var i = 0
        while (i < total) {
            var j = i
            while (j + 1 < total && (order[j + 1] shr 27) == (order[i] shr 27)) {
                j++
                if (j-i+1 > TimelineInputLimits.MAX_SAMPLES_PER_SECOND) throw TimelineReadException(TimelineProblem.TOO_LARGE)
            }
            val same = (i..j).map { k -> all[((order[k] shr 24) and 7).toInt()] to (order[k] and 0xFFFFFF).toInt() }
                .let { rows -> if (rows.size == 1) rows else rows.sortedWith(compareBy({ it.first.lats[it.second] }, { it.first.lons[it.second] }, { it.first.accuracies[it.second] })) }
            var last: Pair<TimelineSamples, Int>? = null
            same.forEach { row ->
                val (s, k) = row
                val p = last
                if (p == null || p.first.lats[p.second] != s.lats[k] || p.first.lons[p.second] != s.lons[k]) out.put(s, k)
                last = row
            }
            i = j + 1
        }
        return out
    }

    private fun put(s: TimelineSamples, k: Int) {
        epochs[size] = s.epochs[k]; lats[size] = s.lats[k]; lons[size] = s.lons[k]; offsets[size] = s.offsets[k]; accuracies[size] = s.accuracies[k]
        size++
    }

    /** First index at or after [epoch]. Only for sorted positions. */
    fun from(epoch: Long): Int {
        var a = 0; var b = size
        while (a < b) { val m = (a + b) ushr 1; if (epochs[m] < epoch) a = m + 1 else b = m }
        return a
    }

    companion object {
        const val MAX = 12_000_000
        private const val NONE = Short.MIN_VALUE
    }
}

/** One decoded file. [source] tells files apart so one can be taken away again. */
class TimelineFile(
    val visits: List<TimelineVisitRecord>, val moves: List<TimelineMoveRecord>, val samples: TimelineSamples, val trips: List<TimelineTripHint>,
    val rejected: Map<TimelineReject, Int>, val records: Int, val bytes: Long, val sections: Set<TimelineSection>,
) {
    val first: Long? get() = listOfNotNull(visits.minOfOrNull { it.start.epoch }, moves.minOfOrNull { it.start.epoch }, if (samples.size > 0) (0 until samples.size).minOf { samples.epoch(it) } else null).minOrNull()
    val last: Long? get() = listOfNotNull(visits.maxOfOrNull { it.end.epoch }, moves.maxOfOrNull { it.end.epoch }, if (samples.size > 0) (0 until samples.size).maxOf { samples.epoch(it) } else null).maxOrNull()
    /** The same export chosen twice, whatever it is called. */
    val fingerprint: String get() = "$bytes/$records/${visits.size}/${moves.size}/${samples.size}/$first/$last"
}
