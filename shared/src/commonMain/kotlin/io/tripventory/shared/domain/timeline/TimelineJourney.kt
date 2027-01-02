package io.tripventory.shared.domain.timeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A piece of the way moved in one manner. [mode] is null when nothing tells how; then the film shows only a light. */
class TimelineWay(val mode: TimelineMode?, val lats: DoubleArray, val lons: DoubleArray, val epochs: LongArray, val km: Double)

/** A country of a journey and when the person left it for the last time. */
data class TimelineLand(val key: String, val minutes: Int, val until: Long)
data class TimelineStop(val town: String, val lat: Double, val lon: Double)

/** From leaving the surroundings of home until coming back. It begins and ends in the middle of the home town, never at the door. */
class TimelineTrip(
    val id: String, val start: TimelineMoment, val end: TimelineMoment, val ways: List<TimelineWay>, val reachKm: Double,
    /** One of several journeys to the same place close to home. It is drawn in a moment and never named. */
    val often: Boolean,
    /** Countries in order, without the home country. */
    val lands: List<TimelineLand>, val town: String?, val stops: List<TimelineStop>,
) {
    val km: Double get() = ways.sumOf { it.km }
    val flown: Boolean get() = ways.any { it.mode == TimelineMode.FLIGHT }
    val month: Int get() = start.month ?: TimelineMoment.monthAt(start.epoch)
}

/** [all] is what the person can choose from; [trips] are the ones in the film. */
class TimelineJourney(
    val year: Int?, val all: List<TimelineTrip>, val trips: List<TimelineTrip>,
    /** The already screened route cannot be simplified/interpolated into excluded space. */
    val preserveRouteGeometry: Boolean = false,
) { val km: Double get() = trips.sumOf { it.km } }

/**
 * Turns one year of recorded movement into journeys. Nothing is invented: the line joins recorded positions, a flight is drawn
 * as the shortest way between the last position before it and the first one after it, and a journey that touches anything the
 * person hid is left out as a whole, because a gap in it would point at the hidden place.
 */
object TimelineJourneys {
    private const val AROUND_KM = 30.0
    private const val LEAST_KM = 45.0
    private const val EDGE = 45 * TimelineMoment.DAY
    /** No passenger aircraft is faster over the ground, and no error of a phone takes more positions. */
    private const val FASTEST_KMH = 1_100.0
    private const val ASTRAY = 60

    private class Track(size: Int) {
        var n = 0; var t = LongArray(size); var lat = DoubleArray(size); var lon = DoubleArray(size)
        val omittedPrivateEpochs = ArrayList<Long>()
        fun add(epoch: Long, a: Double, b: Double) {
            if (n == t.size) { val m = n * 2 + 16; t = t.copyOf(m); lat = lat.copyOf(m); lon = lon.copyOf(m) }
            t[n] = epoch; lat[n] = a; lon[n] = b; n++
        }
        fun km(i: Int, j: Int) = TimelineGeo.meters(lat[i], lon[i], lat[j], lon[j]) / 1000
    }

    /** The year the film opens with: the last one, unless it has only just begun. */
    fun latest(history: TimelineHistory): Int? {
        val cut = history.privacyCutoffEpoch ?: return null
        val year = TimelineMoment.monthAt(cut) / 12
        val years = years(history)
        val begun = history.stays.any { TimelineMoment.monthAt(it.start.epoch) / 12 == year && cut - it.start.epoch > 60 * TimelineMoment.DAY }
        return if (begun || years.none { it < year }) years.lastOrNull { it <= year } ?: years.lastOrNull() else years.last { it < year }
    }

    fun years(history: TimelineHistory): List<Int> = (history.stays.map { it.start.epoch } + history.legs.map { it.start.epoch }).map { TimelineMoment.monthAt(it) / 12 }.distinct().sorted()

    private fun yearStart(year: Int) = kotlinx.datetime.LocalDate(year, 1, 1).toEpochDays().toLong() * TimelineMoment.DAY

    fun find(of: TimelineFacts, atlas: TimelineAtlas): TimelineJourney {
        val history = of.history
        val year = of.edits.from?.let { it / 12 } ?: latest(history) ?: return TimelineJourney(null, emptyList(), emptyList())
        // The stays of such a journey may lie in the other year, and what is hidden there is hidden here.
        val facts = TimelineFacts(history, atlas, of.edits.copy(from = year * 12 - 2, to = year * 12 + 13))
        val cut = history.privacyCutoffEpoch ?: Long.MAX_VALUE
        // A journey over New Year belongs to the year that holds its middle, and is then whole.
        val from = yearStart(year) - EDGE; val until = min(cut, yearStart(year + 1) + EDGE)
        val homes = history.zones.filter { it.privacy == TimelinePrivacy.HOME }
        val track = track(facts, from, until, homes)
        if (track.n < 2) return TimelineJourney(year, emptyList(), emptyList())
        fun home(i: Int) = homes.filter { TimelineGeo.within(it.lat, it.lon, track.lat[i], track.lon[i], AROUND_KM * 1000) }.minByOrNull { TimelineGeo.meters(it.lat, it.lon, track.lat[i], track.lon[i]) }
        val flights = flights(track, history.legs)
        val modes = modes(track, history.legs, flights)
        val found = spans(track, homes, ::home, flights).mapNotNull { r -> trip(track, r.first, r.last, facts, atlas, homes, flights, modes, home(r.first), home(r.last), year) }
        val far = found.map { t -> t to farthest(t, homes) }
        val all = far.map { (t, at) ->
            val same = at != null && t.reachKm < 250 && far.count { (_, other) -> other != null && TimelineGeo.within(at.first, at.second, other.first, other.second, 45_000.0) } >= 3
            if (same) TimelineTrip(t.id, t.start, t.end, t.ways, t.reachKm, true, t.lands, t.town, t.stops) else t
        }
        return TimelineJourney(year, all, all.filter { it.id !in facts.edits.hiddenTrips },
            // Work and other usual places are only left out. Almost everybody has them, so they do not stop the smoothing of roads.
            preserveRouteGeometry = facts.edits.hiddenZones.isNotEmpty() || facts.edits.hiddenCountries.isNotEmpty() ||
                facts.edits.hiddenPlaces.isNotEmpty() || facts.edits.hiddenStays.isNotEmpty() ||
                facts.edits.hiddenMonths.isNotEmpty() || facts.edits.hiddenTrips.isNotEmpty())
    }

    /** Recorded positions, stays and both ends of every ride in one order, without private places and impossible jumps. */
    private fun track(facts: TimelineFacts, from: Long, until: Long, homes: List<TimelineZone>): Track {
        val history = facts.history; val samples = history.samples
        class Row(val t: Long, val lat: Double, val lon: Double)
        val extra = ArrayList<Row>()
        for (s in facts.history.stays) if (s.evidence != TimelineEvidence.SKIPPED && facts.edits.answers[s.id] != false && TimelineReason.SOURCES_DISAGREE !in s.reasons && s.end.epoch in from..until) { extra += Row(max(from, s.start.epoch), s.lat, s.lon); extra += Row(s.end.epoch, s.lat, s.lon) }
        for (l in history.legs) if (l.start.epoch >= from && l.end.epoch <= until && facts.edits.answers[l.id] != false) { extra += Row(l.start.epoch, l.fromLat, l.fromLon); extra += Row(l.end.epoch, l.toLat, l.toLon) }
        extra.sortBy { it.t }
        val closed = history.zones.filter { it !in homes } + facts.edits.hiddenZones
        val out = Track(4096)
        var heldT = 0L; var heldLat = 0.0; var heldLon = 0.0; var held = false
        fun put(t: Long, lat: Double, lon: Double) {
            if (closed.any { it.holds(lat, lon, 600.0) }) {
                // Only what a person hid takes the whole journey away. A journey that begins at work stays, without the place.
                if (facts.edits.hiddenZones.any { it.holds(lat, lon, 600.0) }) out.omittedPrivateEpochs += t
                return
            }
            if (out.n > 0 && TimelineGeo.within(out.lat[out.n - 1], out.lon[out.n - 1], lat, lon, 300.0)) { heldT = t; heldLat = lat; heldLon = lon; held = true; return }
            // The moment of leaving a place matters for the speed of what follows.
            if (held && heldT > out.t[out.n - 1]) out.add(heldT, heldLat, heldLon)
            held = false; out.add(t, lat, lon)
        }
        var i = samples.from(from); var k = 0
        while (true) {
            val a = if (i < samples.size && samples.epoch(i) <= until) samples.epoch(i) else Long.MAX_VALUE
            val b = if (k < extra.size) extra[k].t else Long.MAX_VALUE
            if (a == Long.MAX_VALUE && b == Long.MAX_VALUE) break
            if (b <= a) { extra[k].let { put(it.t, it.lat, it.lon) }; k++ } else { if ((samples.accuracy(i) ?: 0) <= 200) put(a, samples.lat(i), samples.lon(i)); i++ }
        }
        if (held && out.n > 0 && heldT > out.t[out.n - 1]) out.add(heldT, heldLat, heldLon)
        return steady(out)
    }

    /** Positions far off the way, with the way going on where it was, are errors of the phone: one of them, or hours that no aircraft could have reached. */
    private fun steady(t: Track): Track {
        val out = Track(t.n + 1)
        out.omittedPrivateEpochs.addAll(t.omittedPrivateEpochs)
        var i = 0
        while (i < t.n) {
            if (out.n > 0 && i + 1 < t.n) {
                val p = out.n - 1
                fun away(k: Int) = TimelineGeo.meters(out.lat[p], out.lon[p], t.lat[k], t.lon[k]) / 1000
                val a = away(i)
                if (a > 5) {
                    val hours = max(0.0, (t.t[i] - out.t[p]) / 3600.0)
                    if (away(i + 1) < min(a, t.km(i, i + 1)) * .3 && (a / max(1e-3, hours) > 300 || t.t[i + 1] - t.t[i] < 300)) { i++; continue }
                    if (a > 100 + FASTEST_KMH * hours) {
                        val back = (i + 1..min(t.n - 1, i + ASTRAY)).firstOrNull { away(it) < a * .1 }
                        if (back != null && t.t[back] - t.t[i] < 12 * 3_600) { i = back; continue }
                    }
                }
            }
            out.add(t.t[i], t.lat[i], t.lon[i]); i++
        }
        return out
    }

    /** Index ranges that were flown: what Google calls a flight, or what nothing else could have covered. */
    private fun flights(t: Track, legs: List<TimelineLeg>): List<IntRange> {
        val known = legs.filter { it.mode == TimelineMode.FLIGHT && it.meters > 40_000 || it.claimed == TimelineMode.FLIGHT && it.meters > 150_000 }
        val fast = BooleanArray(t.n)
        var k = 0
        for (i in 0 until t.n - 1) {
            val km = t.km(i, i + 1); val hours = max(1e-3, (t.t[i + 1] - t.t[i]) / 3600.0); val speed = km / hours
            while (k < known.size && known[k].end.epoch < t.t[i]) k++
            fast[i] = speed > 350 && km > 30 || km > 900 && speed > 130
            var j = k
            while (!fast[i] && j < known.size && known[j].start.epoch < t.t[i + 1]) {
                val f = known[j]; val common = min(t.t[i + 1], f.end.epoch) - max(t.t[i], f.start.epoch); val middle = (t.t[i] + t.t[i + 1]) / 2
                fast[i] = km > 20 && common > .25 * (f.end.epoch - f.start.epoch) || middle > f.start.epoch && middle < f.end.epoch && speed > 120
                j++
            }
        }
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < t.n - 1) {
            if (!fast[i]) { i++; continue }
            var last = i; var j = i
            while (j < t.n - 1 && t.t[j] - t.t[last + 1] < 1_500) { if (fast[j]) last = j; j++ }
            if (t.km(i, last + 1) >= 40) out += i..last + 1
            i = last + 1
        }
        return out
    }

    private fun modes(t: Track, legs: List<TimelineLeg>, flights: List<IntRange>): Array<TimelineMode?> {
        val out = arrayOfNulls<TimelineMode>(t.n)
        var k = 0
        for (i in 0 until t.n - 1) {
            val middle = (t.t[i] + t.t[i + 1]) / 2
            while (k + 1 < legs.size && legs[k + 1].start.epoch <= middle) k++
            for (j in max(0, k - 2)..min(k, legs.lastIndex)) if (middle in legs[j].start.epoch - 1..legs[j].end.epoch + 1) out[i] = when (val m = legs[j].mode) { TimelineMode.FLIGHT -> TimelineMode.CAR; TimelineMode.RUN -> TimelineMode.WALK; TimelineMode.SUBWAY, TimelineMode.TRAM -> TimelineMode.TRAIN; else -> m } ?: out[i]
        }
        flights.forEach { r -> for (i in r.first until r.last) out[i] = TimelineMode.FLIGHT }
        return out
    }

    private fun spans(t: Track, homes: List<TimelineZone>, home: (Int) -> TimelineZone?, flights: List<IntRange>): List<IntRange> {
        val raw = ArrayList<IntRange>()
        var i = 0
        if (homes.isEmpty()) while (i < t.n) {
            // Without a known home only a long silence ends a journey.
            var j = i; while (j + 1 < t.n && t.t[j + 1] - t.t[j] < 4 * TimelineMoment.DAY) j++
            raw += i..j; i = j + 1
        } else {
            val away = BooleanArray(t.n) { home(it) == null }
            while (i < t.n) {
                if (!away[i]) { i++; continue }
                var j = i; while (j < t.n && away[j]) j++
                raw += max(0, i - 1)..min(j, t.n - 1); i = j
            }
        }
        val out = ArrayList<IntRange>()
        for (r in raw) {
            var a = r.first; var b = r.last
            for (f in flights) if (f.first < b && f.last > a) { a = min(a, f.first); b = max(b, f.last) }
            val last = out.lastOrNull()
            if (last != null && a < last.last) out[out.lastIndex] = last.first..max(b, last.last) else out += a..b
        }
        return out.filter { it.last > it.first }
    }

    private fun trip(
        t: Track, a: Int, b: Int, facts: TimelineFacts, atlas: TimelineAtlas, homes: List<TimelineZone>, flights: List<IntRange>, modes: Array<TimelineMode?>, leaving: TimelineZone?, coming: TimelineZone?, year: Int,
    ): TimelineTrip? {
        val middle = (t.t[a] + t.t[b]) / 2
        if (TimelineMoment.monthAt(middle) / 12 != year) return null
        fun fromHome(lat: Double, lon: Double) = homes.minOfOrNull { TimelineGeo.meters(it.lat, it.lon, lat, lon) / 1000 } ?: TimelineGeo.meters(t.lat[a], t.lon[a], lat, lon) / 1000
        val reach = (a..b).maxOf { fromHome(t.lat[it], t.lon[it]) }
        if (reach < LEAST_KM) return null
        val stays = facts.considered.filter { it.end.epoch > t.t[a] && it.start.epoch < t.t[b] }
        if (stays.any { facts.concealed(it) } || facts.silentBetween(t.t[a], t.t[b]) ||
            t.omittedPrivateEpochs.any { it in t.t[a]..t.t[b] }) return null
        val ways = ArrayList<TimelineWay>()
        var at = a
        for (f in flights.filter { it.first >= a && it.last <= b }) {
            if (f.first < at) continue
            ground(t, at, f.first, modes, ways)
            ways += TimelineWay(TimelineMode.FLIGHT, doubleArrayOf(t.lat[f.first], t.lat[f.last]), doubleArrayOf(t.lon[f.first], t.lon[f.last]), longArrayOf(t.t[f.first], t.t[f.last]), t.km(f.first, f.last))
            at = f.last
        }
        ground(t, at, b, modes, ways)
        if (ways.isEmpty()) return null
        // Both ends stand in the middle of the town, whatever the phone recorded there.
        fun town(zone: TimelineZone) = atlas.towns()?.near(zone.lat, zone.lon)?.let { it.lat to it.lon } ?: (kotlin.math.round(zone.lat * 4) / 4 to kotlin.math.round(zone.lon * 4) / 4)
        leaving?.let(::town)?.let { (la, lo) -> ways[0].lats[0] = la; ways[0].lons[0] = lo }
        coming?.let(::town)?.let { (la, lo) -> ways.last().let { it.lats[it.lats.lastIndex] = la; it.lons[it.lons.lastIndex] = lo } }
        // Check the actual exported geometry after thinning/flight reconstruction and
        // coarse home endpoint substitution. Never join across a removed private point.
        if (ways.any { !TimelineRoutePrivacy.permits(it, facts.edits.hiddenZones, facts.edits.hiddenCountries, atlas) }) return null

        val open = stays.filter { it.evidence == TimelineEvidence.STRONG && it.privacy == null && fromHome(it.lat, it.lon) > AROUND_KM }
        val proven = facts.allCountries.filter { it.evidence == TimelineEvidence.STRONG && it.key !in facts.history.homeCountries }.mapTo(hashSetOf()) { it.key }
        val lands = open.mapNotNull { s -> facts.countryKey(s)?.takeIf { it in proven }?.let { land(it, s.lat, s.lon) to s } }.groupBy({ it.first }, { it.second })
            .map { (key, s) -> TimelineLand(key, s.sumOf { it.minutes }, s.maxOf { it.end.epoch }) }.filter { it.minutes >= 90 }
        val towns = if (facts.edits.countriesOnly) emptyList() else open.mapNotNull { s -> atlas.towns()?.near(s.lat, s.lon)?.let { it to s.minutes } }.groupBy({ it.first }, { it.second }).map { it.key to it.value.sum() }.sortedByDescending { it.second }
        val farthest = (a..b).maxBy { fromHome(t.lat[it], t.lon[it]) }
        return TimelineTrip("t" + (t.t[a] / 3600).toString(36), TimelineMoment(t.t[a], stays.firstOrNull()?.start?.offset), TimelineMoment(t.t[b], stays.lastOrNull()?.end?.offset), ways, reach, false, lands,
            if (facts.edits.countriesOnly) null else towns.firstOrNull()?.first?.id ?: atlas.towns()?.near(t.lat[farthest], t.lon[farthest], 60.0)?.id,
            towns.filter { it.second >= 7 * 60 }.take(5).map { (town, _) -> TimelineStop(town.id, town.lat, town.lon) })
    }

    /** Islands that people do not call by the name of their country. */
    private fun land(key: String, lat: Double, lon: Double): String = when {
        key == "ESP" && lat < 30 -> REGION + "canary"
        key == "PRT" && lon < -24 -> REGION + "azores"
        key == "PRT" && lon < -15 -> REGION + "madeira"
        else -> key
    }

    private class Piece(var mode: TimelineMode?, val at: MutableList<Int>, var km: Double)

    /** The way over land and water from [from] to [to]: points a kilometre apart, and a new piece only for a real change of transport. */
    private fun ground(t: Track, from: Int, to: Int, modes: Array<TimelineMode?>, out: MutableList<TimelineWay>) {
        if (to <= from) return
        val points = arrayListOf(from)
        for (i in from + 1..to) if (i == to || t.km(points.last(), i) >= 1.2) points += i
        val pieces = ArrayList<Piece>()
        for ((p, q) in points.zipWithNext()) {
            val share = HashMap<TimelineMode?, Double>()
            for (i in p until q) share[modes[i]] = (share[modes[i]] ?: 0.0) + t.km(i, i + 1) + 1e-6
            val mode = share.filterKeys { it != null }.maxByOrNull { it.value }?.takeIf { it.value >= (share[null] ?: 0.0) * .5 }?.key
            val last = pieces.lastOrNull(); val km = t.km(p, q)
            if (last != null && last.mode == mode) { last.at += q; last.km += km } else pieces += Piece(mode, mutableListOf(p, q), km)
        }
        val total = pieces.sumOf { it.km }
        // A short ride from one airport to another says nothing.
        if (total < 15 && out.isNotEmpty()) return
        while (pieces.size > 1) {
            val least = pieces.indices.minBy { pieces[it].km / max(LIMIT[pieces[it].mode] ?: 12.0, total * .05) }
            if (pieces[least].let { it.mode != null && it.km >= max(LIMIT[it.mode] ?: 12.0, total * .05) || it.km > 60 }) break
            val gone = pieces.removeAt(least)
            if (least > 0) { pieces[least - 1].at += gone.at.drop(1); pieces[least - 1].km += gone.km } else { pieces[0].at.addAll(0, gone.at.dropLast(1)); pieces[0].km += gone.km }
            var i = 1
            while (i < pieces.size) if (pieces[i].mode == pieces[i - 1].mode) { pieces[i - 1].at += pieces[i].at.drop(1); pieces[i - 1].km += pieces[i].km; pieces.removeAt(i) } else i++
        }
        pieces.forEach { p -> out += TimelineWay(p.mode, DoubleArray(p.at.size) { t.lat[p.at[it]] }, DoubleArray(p.at.size) { t.lon[p.at[it]] }, LongArray(p.at.size) { t.t[p.at[it]] }, p.km) }
    }

    private val LIMIT = mapOf(TimelineMode.WALK to 7.0, TimelineMode.SKI to 6.0, TimelineMode.BIKE to 9.0, TimelineMode.FERRY to 6.0, TimelineMode.TRAIN to 20.0, TimelineMode.BUS to 20.0, TimelineMode.CAR to 12.0)

    private fun farthest(trip: TimelineTrip, homes: List<TimelineZone>): Pair<Double, Double>? = trip.ways.flatMap { w -> w.lats.indices.map { w.lats[it] to w.lons[it] } }
        .maxByOrNull { (la, lo) -> homes.minOfOrNull { TimelineGeo.meters(it.lat, it.lon, la, lo) } ?: (abs(la) + abs(lo)) }

    const val REGION = "region:"
}
