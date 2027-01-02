package io.tripventory.shared.domain.timeline

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Builds one history out of decoded files. The result depends only on what the files say: not on their order, the
 * device's zone, the account or the chosen film.
 */
class TimelineAnalyzer(private val atlas: TimelineAtlas) {
    private class Draft(
        var start: TimelineMoment, var end: TimelineMoment, val lat: Double, val lon: Double, val origin: TimelineOrigin, var positions: Int,
        var label: String?, var probability: Double?, val sources: MutableSet<Int>, val inside: MutableList<Pair<Double, Double>> = mutableListOf(),
        val reasons: MutableSet<TimelineReason> = linkedSetOf(), var evidence: TimelineEvidence = TimelineEvidence.STRONG, var loose: Boolean = false,
    ) { val minutes get() = (end.epoch - start.epoch) / 60 }

    /** [pulse] is called every few milliseconds of work, so a single-threaded host can draw and stop it. */
    suspend fun analyze(files: List<TimelineFile>, pulse: suspend () -> Unit = {}): TimelineHistory {
        if (files.size > TimelineInputLimits.MAX_FILES ||
            files.sumOf { it.visits.size.toLong() + it.moves.size + it.trips.size } > TimelineInputLimits.MAX_SEMANTIC_RECORDS ||
            files.sumOf { it.records.toLong() } > TimelineInputLimits.MAX_STREAM_RECORDS) throw TimelineReadException(TimelineProblem.TOO_LARGE)
        val samples = (files.firstOrNull()?.samples ?: TimelineSamples(1)).merged(files.drop(1).map { it.samples }); pulse()
        val legs = TimelineLegs.join(files.flatMapIndexed { i, f -> f.moves.map { it.copy(source = i) } }) { lat, lon -> atlas.water(lat, lon) }; pulse()
        val visits = joinVisits(files.flatMapIndexed { i, f -> f.visits.map { it.copy(source = i) } }); pulse()
        val traces = recover(samples, visits, legs, pulse); pulse()
        val drafts = (visits + traces).sortedWith(compareBy({ it.start.epoch }, { it.lat }, { it.lon }))
        drafts.forEach { d ->
            if (d.origin == TimelineOrigin.TRACE) d.reasons += TimelineReason.FROM_TRACE
            when {
                d.minutes >= 30 -> d.reasons += TimelineReason.LONG_STAY
                else -> { d.reasons += TimelineReason.SHORT_STOP; d.weaken(TimelineEvidence.REVIEW) }
            }
            if (d.origin == TimelineOrigin.TRACE && d.positions < 6) { d.reasons += TimelineReason.FEW_POSITIONS; d.weaken(TimelineEvidence.REVIEW) }
            if ((d.probability ?: 1.0) < .25) { d.reasons += TimelineReason.LOW_CONFIDENCE; d.weaken(TimelineEvidence.REVIEW) }
        }
        transit(drafts, legs, samples)
        jumps(drafts, legs)
        disagreement(drafts)
        pulse()
        val zones = zones(drafts)
        val latestRawEpoch = files.mapNotNull { it.last }.maxOrNull()
        val recentFrom = latestRawEpoch?.minus(48 * TimelineMoment.HOUR)
        val used = HashMap<String, Int>()
        val stays = drafts.map { d ->
            val hit = atlas.country(d.lat, d.lon)
            val privacy = zones.firstOrNull { it.holds(d.lat, d.lon) }?.privacy ?: TimelinePrivacy.RECENT.takeIf { recentFrom != null && d.end.epoch >= recentFrom }
            if (hit == null) { d.reasons += TimelineReason.AT_SEA; d.weaken(TimelineEvidence.REVIEW) }
            if (hit?.certain == false) d.reasons += TimelineReason.NEAR_BORDER
            val base = id(d.start.epoch, d.lat, d.lon)
            val n = used.getOrPut(base) { 0 }; used[base] = n + 1
            TimelineStay(if (n == 0) base else "$base-$n", d.start, d.end, d.lat, d.lon, d.origin, d.evidence, d.reasons.toSet(), d.positions, hit?.key,
                hit?.certain == true, atlas.shore(d.lat, d.lon), privacy, d.sources.toSet(), d.inside.toList())
        }
        pulse()
        val homes = zones.filter { it.privacy == TimelinePrivacy.HOME }
        val homeCountries = homes.mapNotNull { atlas.country(it.lat, it.lon)?.key }.toSet()
        return TimelineHistory(stays, legs, samples, files.flatMap { it.trips }.distinct().sortedWith(compareBy({ it.start.epoch }, { it.end.epoch })), coverage(stays, legs, samples), zones, homeCountries,
            TimelineReject.entries.mapNotNull { why -> files.sumOf { it.rejected[why] ?: 0 }.takeIf { it > 0 }?.let { why to it } }.toMap(),
            files.sumOf { it.records }, files.sumOf { it.visits.size }, files.size, atlas.version, latestRawEpoch)
    }

    private fun Draft.weaken(to: TimelineEvidence) { if (to > evidence) evidence = to }

    /** Parents, children and repeated exports of one stay become one draft. */
    private fun joinVisits(records: List<TimelineVisitRecord>): List<Draft> {
        val out = mutableListOf<Draft>()
        // Longest first on equal starts, so a building takes in the shop inside it.
        records.sortedWith(compareBy<TimelineVisitRecord>({ it.start.epoch }, { -it.end.epoch }, { it.level }, { it.lat }, { it.lon }, { it.start.offset ?: Int.MIN_VALUE })).forEach { r ->
            val same = out.asReversed().asSequence().take(12).firstOrNull { d ->
                val common = minOf(d.end.epoch, r.end.epoch) - maxOf(d.start.epoch, r.start.epoch)
                val shorter = minOf(d.end.epoch - d.start.epoch, r.end.epoch - r.start.epoch)
                (common > 0 && common >= shorter * .5 && TimelineGeo.within(d.lat, d.lon, r.lat, r.lon, if (r.level > 0) 2_500.0 else 400.0)) ||
                    // Google closes a stay at midnight and opens it again.
                    (r.level == 0 && common in -600..0 && TimelineGeo.within(d.lat, d.lon, r.lat, r.lon, 120.0))
            }
            if (same == null) {
                out += Draft(r.start, r.end, r.lat, r.lon, TimelineOrigin.VISIT, 0, r.label, r.probability, mutableSetOf(r.source))
            } else {
                if (r.end.epoch > same.end.epoch) same.end = r.end
                if (same.start.offset == null && r.start.offset != null && r.start.epoch == same.start.epoch) same.start = r.start
                same.sources += r.source
                same.label = same.label ?: r.label
                if (r.probability != null) same.probability = maxOf(same.probability ?: 0.0, r.probability)
                if (!TimelineGeo.within(same.lat, same.lon, r.lat, r.lon, 30.0) && same.inside.size < 24) same.inside += r.lat to r.lon
            }
        }
        return out
    }

    /** Stays Google left out: positions that kept to one spot, then slow walks inside one place. Gaps are never filled in. */
    private suspend fun recover(samples: TimelineSamples, visits: List<Draft>, legs: List<TimelineLeg>, pulse: suspend () -> Unit): List<Draft> {
        val busy = (visits.map { it.start.epoch to it.end.epoch } + legs.filter { it.mode != null && !it.mode.local }.map { it.start.epoch to it.end.epoch }).sortedBy { it.first }
        // Joined intervals, so membership is a single forward walk.
        val joined = mutableListOf<LongArray>()
        busy.forEach { (a, b) -> val l = joined.lastOrNull(); if (l != null && a <= l[1] + 60) l[1] = maxOf(l[1], b) else joined += longArrayOf(a, b) }
        val out = mutableListOf<Draft>()
        suspend fun pass(radius: Double, minutes: Long, least: Int, loose: Boolean) {
            var at = 0
            val taken = (joined + out.map { longArrayOf(it.start.epoch, it.end.epoch) }).sortedBy { it[0] }
            fun free(i: Int): Boolean {
                val t = samples.epoch(i)
                while (at < taken.size && taken[at][1] < t) at++
                return at >= taken.size || t < taken[at][0]
            }
            var i = 0
            var next = PULSE
            while (i < samples.size) {
                if (i >= next) { pulse(); next = i + PULSE }
                if ((samples.accuracy(i) ?: 0) > 200 || !free(i)) { i++; continue }
                var j = i; var n = 1; var lat = samples.lat(i); var lon = samples.lon(i); var k = i + 1
                while (k < samples.size) {
                    if ((samples.accuracy(k) ?: 0) > 200) { k++; continue }
                    if (samples.epoch(k) - samples.epoch(j) > 20 * 60 || !TimelineGeo.within(lat / n, lon / n, samples.lat(k), samples.lon(k), radius)) break
                    if (at < taken.size && samples.epoch(k) >= taken[at][0]) break
                    lat += samples.lat(k); lon += samples.lon(k); n++; j = k; k++
                }
                if (n >= least && samples.epoch(j) - samples.epoch(i) >= minutes * 60) {
                    out += Draft(samples.moment(i), samples.moment(j), lat / n, lon / n, TimelineOrigin.TRACE, n, null, null, mutableSetOf(0), loose = loose)
                    i = j + 1
                } else i++
            }
        }
        pass(150.0, 10, 3, false)
        pass(600.0, 30, 6, true)
        // A stop next to a recorded visit is its edge, not another visit.
        return out.filter { t -> visits.none { v -> t.start.epoch - v.end.epoch in -900..900 && near(t, v) || v.start.epoch - t.end.epoch in -900..900 && near(t, v) } }
    }

    private fun near(a: Draft, b: Draft) = TimelineGeo.within(a.lat, a.lon, b.lat, b.lon, 400.0)

    /** Changing planes, staying on board and a call at a port do not prove a visit, whatever the clock says. */
    private fun transit(drafts: List<Draft>, legs: List<TimelineLeg>, samples: TimelineSamples) {
        val air = legs.filter { it.mode == TimelineMode.FLIGHT }
        val sea = legs.filter { it.mode == TimelineMode.FERRY }
        drafts.forEach { d ->
            val aboard = (air + sea).any { l -> minOf(l.end.epoch, d.end.epoch) - maxOf(l.start.epoch, d.start.epoch) > (d.end.epoch - d.start.epoch) * .6 }
            if (aboard) { d.reasons += TimelineReason.ON_BOARD; d.evidence = TimelineEvidence.SKIPPED }
        }
        air.zipWithNext { arriving, leaving ->
            val from = arriving.end.epoch; val to = leaving.start.epoch
            if (to <= from || to - from > 40 * TimelineMoment.HOUR || !TimelineGeo.within(arriving.toLat, arriving.toLon, leaving.fromLat, leaving.fromLon, 9_000.0)) return@zipWithNext
            val between = drafts.filter { it.start.epoch < to - 300 && it.end.epoch > from + 300 }
            fun outside(lat: Double, lon: Double) = !TimelineGeo.within(arriving.toLat, arriving.toLon, lat, lon, 6_000.0) && !TimelineGeo.within(leaving.fromLat, leaving.fromLon, lat, lon, 6_000.0)
            var wandered = between.any { outside(it.lat, it.lon) }
            var i = samples.from(from + 600)
            while (!wandered && i < samples.size && samples.epoch(i) < to - 600) { wandered = (samples.accuracy(i) ?: 0) <= 200 && outside(samples.lat(i), samples.lon(i)); i++ }
            // Without a trace outside the airport even a whole night there may be airside. Only the person knows.
            if (!wandered) between.forEach { it.reasons += TimelineReason.AIRPORT_TRANSIT; it.weaken(if (to - from <= 12 * TimelineMoment.HOUR) TimelineEvidence.SKIPPED else TimelineEvidence.REVIEW) }
        }
        air.forEach { l ->
            // Google may start a flight at the hotel, so only the length of a wait speaks for the airport.
            drafts.filter { it.end.epoch in l.start.epoch - 6 * TimelineMoment.HOUR..l.start.epoch + 900 && it.minutes < 360 && TimelineGeo.within(it.lat, it.lon, l.fromLat, l.fromLon, 3_000.0) ||
                it.start.epoch in l.end.epoch - 900..l.end.epoch + 2 * TimelineMoment.HOUR && it.minutes < 180 && TimelineGeo.within(it.lat, it.lon, l.toLat, l.toLon, 3_000.0) }
                .forEach { it.reasons += TimelineReason.AIRPORT_ONLY; it.weaken(TimelineEvidence.REVIEW) }
        }
        sea.zipWithNext { a, b ->
            val from = a.end.epoch; val to = b.start.epoch
            if (to - from !in 0..3 * TimelineMoment.HOUR) return@zipWithNext
            val between = drafts.filter { it.start.epoch < to && it.end.epoch > from }
            if (between.isNotEmpty() && between.all { TimelineGeo.within(a.toLat, a.toLon, it.lat, it.lon, 800.0) }) {
                between.forEach { it.reasons += TimelineReason.PORT_CALL; it.weaken(if (to - from < 45 * 60) TimelineEvidence.SKIPPED else TimelineEvidence.REVIEW) }
            }
        }
    }

    /** A stay nobody could have reached from the one before or left for the next. */
    private fun jumps(drafts: List<Draft>, legs: List<TimelineLeg>) {
        val solid = drafts.filter { it.evidence != TimelineEvidence.SKIPPED }
        fun fast(a: Draft, b: Draft): Boolean {
            val d = TimelineGeo.meters(a.lat, a.lon, b.lat, b.lon)
            return d > 80_000 && d / maxOf(60L, b.start.epoch - a.end.epoch) * 3.6 > 1_100
        }
        solid.forEachIndexed { i, d ->
            val a = solid.getOrNull(i - 1); val b = solid.getOrNull(i + 1)
            if (a != null && b != null && fast(a, d) && fast(d, b) && !fast(a, b)) { d.reasons += TimelineReason.GPS_JUMP; d.evidence = TimelineEvidence.SKIPPED }
        }
    }

    /** Two phones in two places at once: one of them was not with the person. */
    private fun disagreement(drafts: List<Draft>) {
        for (i in drafts.indices) for (j in i + 1 until drafts.size) {
            val a = drafts[i]; val b = drafts[j]
            if (b.start.epoch >= a.end.epoch) break
            if (a.evidence == TimelineEvidence.SKIPPED || b.evidence == TimelineEvidence.SKIPPED) continue
            if (minOf(a.end.epoch, b.end.epoch) - b.start.epoch > 20 * 60 && !TimelineGeo.within(a.lat, a.lon, b.lat, b.lon, 25_000.0)) {
                listOf(a, b).forEach { it.reasons += TimelineReason.SOURCES_DISAGREE; it.weaken(TimelineEvidence.REVIEW) }
            }
        }
    }

    /** Home, work and everything visited week after week. Found by habit too, because many exports carry no labels. */
    private fun zones(drafts: List<Draft>): List<TimelineZone> {
        class Cell { var lat = 0.0; var lon = 0.0; var n = 0; var minutes = 0L; var nights = 0; val weeks = hashSetOf<Long>(); var home = 0; var work = 0 }
        val cells = HashMap<Long, Cell>()
        fun key(lat: Double, lon: Double) = floor(lat / CELL).toLong() * 1_000_000 + floor(lon / CELL).toLong()
        drafts.forEach { d ->
            val c = cells.getOrPut(key(d.lat, d.lon)) { Cell() }
            c.lat += d.lat; c.lon += d.lon; c.n++; c.minutes += d.minutes
            var week = d.start.epoch / WEEK
            while (week <= d.end.epoch / WEEK) { c.weeks += week; week++ }
            if (d.minutes >= 300 && (d.end.epoch - d.start.epoch > 14 * TimelineMoment.HOUR || (d.end.hour ?: -1) in 4..11)) c.nights++
            val label = d.label?.uppercase().orEmpty()
            if (label.endsWith("HOME")) c.home++ else if (label.endsWith("WORK")) c.work++
        }
        val spanWeeks = drafts.flatMap { listOf(it.start.epoch / WEEK, it.end.epoch / WEEK) }.let { if (it.isEmpty()) 0 else it.max() - it.min() + 1 }
        val routine = cells.values.filter { it.home > 0 || it.work > 0 || it.weeks.size >= 8 && it.weeks.size * 10 >= spanWeeks }
        // No label anywhere: the place of most nights is taken for home rather than shown.
        val guessed = if (routine.any { it.home > 0 }) null else cells.values.filter { it.nights >= 5 && it.weeks.size >= 4 && it.weeks.size * 4 >= spanWeeks }.maxWithOrNull(compareBy({ it.nights }, { it.minutes }, { it.lat }))
        return (routine + listOfNotNull(guessed)).distinct().map { c ->
            val why = when { c.home > 0 || c === guessed -> TimelinePrivacy.HOME; c.work > 0 -> TimelinePrivacy.WORK; else -> TimelinePrivacy.ROUTINE }
            TimelineZone(c.lat / c.n, c.lon / c.n, if (why == TimelinePrivacy.HOME) 2_000.0 else 800.0, why)
        }.sortedWith(compareBy({ it.privacy }, { it.lat }, { it.lon }))
    }

    private fun coverage(stays: List<TimelineStay>, legs: List<TimelineLeg>, samples: TimelineSamples): List<TimelineCoverageMonth> {
        val seen = HashMap<Int, IntArray>()
        fun slot(epoch: Long) = seen.getOrPut(TimelineMoment.monthAt(epoch)) { IntArray(3) }
        stays.forEach { slot(it.start.epoch)[if (it.origin == TimelineOrigin.VISIT && it.evidence != TimelineEvidence.SKIPPED) 0 else 2]++ }
        legs.forEach { slot(it.start.epoch)[2]++ }
        for (i in 0 until samples.size) slot(samples.epoch(i))[1]++
        if (seen.isEmpty()) return emptyList()
        return (seen.keys.min()..seen.keys.max()).map { m ->
            val c = seen[m]
            TimelineCoverageMonth(m, when {
                c == null -> TimelineCoverage.NONE
                c[0] >= 4 && c[1] >= 60 -> TimelineCoverage.DETAILED
                c[0] >= 4 -> TimelineCoverage.VISITS
                else -> TimelineCoverage.WEAK
            })
        }
    }

    companion object {
        private const val WEEK = 7 * TimelineMoment.DAY
        private const val CELL = .004
        private const val PULSE = 40_000
        /** Same minute and same hundred metres: the same stay, whichever phone wrote it. */
        private fun id(epoch: Long, lat: Double, lon: Double) =
            "s${(epoch / 60).toString(36)}.${((lat + 90) * 1000).roundToInt().toString(36)}.${((lon + 180) * 1000).roundToInt().toString(36)}"
    }
}
