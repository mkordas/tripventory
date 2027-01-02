package io.tripventory.shared.domain.timeline

import kotlin.math.abs

/**
 * Turns Google's movement classes into rides the film may show. Every class has its own rule, because the classifier is
 * weak in different ways: it takes a ferry for a car and a car for a motorcycle. A rule that is not met leaves the leg
 * without a class. Nothing is upgraded to make a rare icon appear.
 */
internal object TimelineLegs {
    fun join(records: List<TimelineMoveRecord>, atSea: (Double, Double) -> Boolean): List<TimelineLeg> {
        val sorted = records.sortedWith(compareBy({ it.start.epoch }, { it.end.epoch }, { it.fromLat }, { it.fromLon }, { it.mode?.ordinal ?: 99 }, { it.probability ?: 0.0 }))
        val unique = mutableListOf<TimelineLeg>()
        sorted.forEach { r ->
            val leg = TimelineLeg("m${r.start.epoch.toString(36)}", r.start, r.end, r.mode?.takeIf { holds(it, r, atSea) }, r.mode,
                r.fromLat, r.fromLon, r.toLat, r.toLon, setOf(r.source))
            val last = unique.lastOrNull()
            // The same ride seen by two phones or exported twice.
            if (last != null && leg.start.epoch < last.end.epoch && overlap(last, leg) > .7) {
                unique[unique.lastIndex] = last.copy(sources = last.sources + leg.sources, mode = last.mode ?: leg.mode, claimed = last.claimed ?: leg.claimed,
                    start = if (last.start.offset == null && leg.start.epoch == last.start.epoch) leg.start else last.start)
            } else unique += leg
        }
        val out = mutableListOf<TimelineLeg>()
        unique.forEach { leg ->
            val last = out.lastOrNull()
            val before = out.getOrNull(out.size - 2)
            when {
                last != null && continues(last, leg) -> out[out.lastIndex] = last.copy(end = maxOf(last.end, leg.end, compareBy { it.epoch }), toLat = leg.toLat, toLon = leg.toLon, sources = last.sources + leg.sources)
                // Car, a minute of bus, car again: the class blinked and nobody changed.
                last != null && before != null && blink(last) && continues(before, leg, 15 * 60) -> {
                    out.removeAt(out.lastIndex)
                    out[out.lastIndex] = before.copy(end = leg.end, toLat = leg.toLat, toLon = leg.toLon, sources = before.sources + last.sources + leg.sources)
                }
                else -> out += leg
            }
        }
        return out.groupBy { it.id }.flatMap { (_, same) -> if (same.size == 1) same else same.mapIndexed { i, l -> if (i == 0) l else l.copy(id = l.id + "-$i") } }.sortedBy { it.start.epoch }
    }

    private fun overlap(a: TimelineLeg, b: TimelineLeg): Double {
        val common = minOf(a.end.epoch, b.end.epoch) - maxOf(a.start.epoch, b.start.epoch)
        return common.toDouble() / maxOf(1L, minOf(a.end.epoch - a.start.epoch, b.end.epoch - b.start.epoch))
    }

    private fun blink(leg: TimelineLeg) = leg.end.epoch - leg.start.epoch <= 4 * 60 && leg.meters < 1_500 && leg.mode !in setOf(TimelineMode.FLIGHT, TimelineMode.FERRY)

    private fun continues(a: TimelineLeg, b: TimelineLeg, pause: Long = 10 * 60): Boolean {
        if (a.mode == null || a.mode != b.mode) return false
        // Two flights with a stop are two flights, however short the stop.
        val wait = if (a.mode == TimelineMode.FLIGHT) 5 * 60 else pause
        val reach = if (a.mode.local) 400.0 else 2_000.0
        return b.start.epoch - a.end.epoch in -60..wait && TimelineGeo.within(a.toLat, a.toLon, b.fromLat, b.fromLon, reach)
    }

    private fun holds(mode: TimelineMode, r: TimelineMoveRecord, atSea: (Double, Double) -> Boolean): Boolean {
        val meters = TimelineGeo.meters(r.fromLat, r.fromLon, r.toLat, r.toLon)
        val seconds = r.end.epoch - r.start.epoch
        if (seconds < 60) return false
        val kmh = meters / seconds * 3.6
        val p = r.probability ?: .5
        fun water(): Boolean {
            val step = if (abs(r.toLon - r.fromLon) > 180) return false else .25
            return listOf(step, .5, 1 - step).count { t -> atSea(r.fromLat + (r.toLat - r.fromLat) * t, r.fromLon + (r.toLon - r.fromLon) * t) } >= 2
        }
        return when (mode) {
            // Distance and speed say more than the class: nothing else covers 250 km at 300 km/h but a fast train.
            TimelineMode.FLIGHT -> kmh in 120.0..1_150.0 && (p >= .5 && meters > 150_000 && kmh > 220 || p >= .8 && meters > 60_000)
            // A crossing needs water between its ends. The class alone is often a road along the shore.
            TimelineMode.FERRY -> meters > 400 && kmh in 2.0..90.0 && p >= .35 && water()
            TimelineMode.TRAIN -> p >= .6 && meters > 2_000 && kmh in 12.0..330.0
            TimelineMode.SUBWAY -> p >= .6 && meters in 400.0..60_000.0 && kmh in 6.0..110.0
            TimelineMode.TRAM -> p >= .6 && meters in 300.0..40_000.0 && kmh in 4.0..70.0
            TimelineMode.BUS -> p >= .65 && meters > 500 && kmh in 4.0..110.0
            TimelineMode.CAR -> p >= .5 && meters > 300 && kmh < 190
            TimelineMode.BIKE -> p >= .6 && meters > 400 && kmh in 4.0..50.0
            TimelineMode.WALK -> p >= .5 && kmh < 9
            TimelineMode.RUN -> p >= .7 && meters > 300 && kmh in 5.0..22.0
            TimelineMode.SKI -> p >= .65 && kmh < 110
            // Google's weakest class: kept as a claim a person can accept, never shown by itself.
            TimelineMode.MOTORCYCLE -> false
        }
    }
}
