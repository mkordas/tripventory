package io.tripventory.shared.domain.wrapped

/** Every duration of the film in one place. Values are microseconds of film time, never device time. */
data class TravelFilmTiming(
    val titleMicros: Long = 1_200_000,
    val toGlobeMicros: Long = 500_000,
    /** Route kilometres drawn in one second of film, before the two limits below. */
    val kmPerSecond: Double = 20_000.0,
    val minLegMicros: Long = 550_000,
    val maxLegMicros: Long = 850_000,
    val gapMicros: Long = 120_000,
    /** Extra camera flight when the next leg starts farther away than [continuityKm], or somewhere unknown. */
    val repositionMicros: Long = 350_000,
    val continuityKm: Double = 200.0,
    /** Extra time for the camera to come down to the first of several crossings by ferry or helicopter, and to leave after the last. */
    val approachMicros: Long = 550_000,
    val labelLeadMicros: Long = 150_000,
    val labelMinMicros: Long = 550_000,
    val labelMaxMicros: Long = 1_000_000,
    val originLeadMicros: Long = 50_000,
    /** Pause between two place labels, so they are never on screen together. */
    val labelClearMicros: Long = 20_000,
    val labelFadeMicros: Long = 60_000,
    val zoomOutMicros: Long = 1_200_000,
    val finaleMicros: Long = 2_500_000,
    /** Below this a label is a flicker, so in a very full year the film names only as many places as can be read. */
    val labelReadableMicros: Long = 250_000,
    /** The same for the name of a country. A country that was not named before is always named. */
    val countryReadableMicros: Long = 200_000,
    /** How long the origin stays named on a leg that takes many seconds. */
    val originMaxMicros: Long = Long.MAX_VALUE,
    /** The whole film. Journeys are told faster to stay below the maximum, and at most [MAX_STRETCH] times slower to reach the minimum. */
    val minTotalMicros: Long = 0,
    val maxTotalMicros: Long = TravelFilmTimeline.MAX_MICROS,
) {
    /** The journey part [scale] times as long. Title, zoom-out and finale keep their length. */
    fun scaled(scale: Double): TravelFilmTiming {
        fun Long.by() = (this * scale).toLong()
        return copy(kmPerSecond = kmPerSecond / scale, minLegMicros = minLegMicros.by(), maxLegMicros = maxLegMicros.by(), gapMicros = gapMicros.by(),
            repositionMicros = repositionMicros.by(), approachMicros = approachMicros.by(), labelLeadMicros = labelLeadMicros.by(), originLeadMicros = originLeadMicros.by(),
            labelClearMicros = labelClearMicros.by(), labelFadeMicros = labelFadeMicros.by().coerceAtLeast(20_000))
    }

    /** A crossing takes a little longer than a short flight, by ferry and by helicopter alike, because the camera has to come down to it. */
    fun legMicros(leg: TravelFilmLeg): Long {
        val km = leg.distanceKm
        val usual = if (km == null || !km.isFinite()) minLegMicros else (km / kmPerSecond * 1_000_000).coerceIn(minLegMicros.toDouble(), maxLegMicros.toDouble()).toLong()
        return if (leg.kind.crossing) (usual * CROSSING_TIMES).toLong() else usual
    }

    companion object {
        const val MAX_STRETCH = 1.9
        const val CROSSING_TIMES = 1.6

        /** The usual pace of a film. A highlight is shorter than a year, but gives each flight and its last picture more time. */
        fun of(film: TravelFilmData): TravelFilmTiming {
            val short = TravelFilmTiming(titleMicros = 1_700_000, finaleMicros = 3_400_000, minTotalMicros = 9_000_000, maxTotalMicros = 18_000_000)
            // The camera stands still over these, so it never has to fly to the next leg.
            val still = short.copy(repositionMicros = 0, minLegMicros = 450_000, maxLegMicros = 750_000, gapMicros = 100_000, maxTotalMicros = 15_000_000)
            return when (film.highlight?.kind) {
                null -> TravelFilmTiming()
                TravelFilmHighlightKind.PEAK_MONTH -> short
                TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> short.copy(kmPerSecond = 1_800.0, minLegMicros = 4_200_000, maxLegMicros = 5_600_000,
                    originMaxMicros = 1_500_000, zoomOutMicros = 1_400_000, minTotalMicros = 0)
                TravelFilmHighlightKind.NEW_PLACES -> short.copy(gapMicros = 160_000, repositionMicros = 600_000, maxTotalMicros = 22_000_000)
                TravelFilmHighlightKind.TOP_AIRPORT, TravelFilmHighlightKind.TOP_ROUTE -> still
                TravelFilmHighlightKind.DISTANCE -> still.copy(minLegMicros = 260_000, maxLegMicros = 600_000, gapMicros = 60_000, maxTotalMicros = 14_000_000)
            }
        }
    }
}

/** One leg on the film axis. [startMicros] until [endMicros] is the drawn journey; the label window may outlive it. */
data class TravelFilmBeat(
    val index: Int,
    val leg: TravelFilmLeg,
    val startMicros: Long,
    val endMicros: Long,
    /** The camera flew here from an unrelated or unknown place. No line is ever drawn for that. */
    val repositioned: Boolean,
    val labelStartMicros: Long,
    val labelEndMicros: Long,
    /** When the origin is named: at the start of the film and after the camera flew somewhere else. Otherwise null. */
    val originLabelMicros: Pair<Long, Long>? = null,
) {
    /** False only in a year so full that naming every place would flicker. The journey itself is always shown. */
    val named: Boolean get() = labelEndMicros > labelStartMicros
}

/** The country in the lower part of the picture; legs that arrive in the same country share one uninterrupted span. */
data class TravelFilmCountrySpan(val point: TravelFilmPoint, val startMicros: Long, val endMicros: Long)

/**
 * The film axis, at most [MAX_MICROS] long. A year with more journeys than fit at the usual pace is told faster, evenly for every
 * leg; no leg is merged or left out. The picture depends only on the moment, so the preview and the exported file agree.
 */
class TravelFilmTimeline(val film: TravelFilmData, usualTiming: TravelFilmTiming = TravelFilmTiming.of(film)) {
    /** 1.0 at the usual pace, less when the journeys had to be told faster to stay within the limit, more in a very short highlight. */
    val pace: Double
    val timing: TravelFilmTiming
    val beats: List<TravelFilmBeat>
    val countries: List<TravelFilmCountrySpan>

    private val newCodes: Set<String>? = film.highlight?.takeIf { it.kind == TravelFilmHighlightKind.NEW_PLACES }?.places?.mapNotNullTo(HashSet()) { it.code }

    /** A film about new places names only those; the other end of such a flight is on the globe, but without its name. */
    fun names(point: TravelFilmPoint): Boolean = newCodes == null || point.code in newCodes

    /** First moment at which only the globe is on screen. */
    val globeMicros: Long = usualTiming.titleMicros + usualTiming.toGlobeMicros
    val journeyEndMicros: Long
    val finaleMicros: Long
    val totalMicros: Long
    val totalFrames: Int

    init {
        val still = globeMicros + usualTiming.zoomOutMicros + usualTiming.finaleMicros
        val journeys = film.legs.withIndex().sumOf { (i, leg) ->
            val previous = film.legs.getOrNull(i - 1)
            usualTiming.legMicros(leg) + if (previous == null) 0L
                else usualTiming.gapMicros + arrivalMicros(previous, leg, usualTiming)
        }
        pace = when {
            still + journeys > usualTiming.maxTotalMicros -> (usualTiming.maxTotalMicros - still).toDouble() / journeys
            journeys > 0 && still + journeys < usualTiming.minTotalMicros ->
                ((usualTiming.minTotalMicros - still).toDouble() / journeys).coerceAtMost(TravelFilmTiming.MAX_STRETCH)
            else -> 1.0
        }
        timing = if (pace == 1.0) usualTiming else usualTiming.scaled(pace)
        data class Slot(val start: Long, val end: Long, val repositioned: Boolean)
        val slots = ArrayList<Slot>(film.legs.size)
        film.legs.forEachIndexed { i, leg ->
            val previous = film.legs.getOrNull(i - 1)
            val moved = previous != null && !continues(previous.to, leg.from, timing)
            val start = if (previous == null) globeMicros
                else slots.last().end + timing.gapMicros + arrivalMicros(previous, leg, timing)
            slots += Slot(start, start + timing.legMicros(leg), moved)
        }
        val all = film.legs.mapIndexed { i, leg ->
            val slot = slots[i]
            val from = slot.end - timing.labelLeadMicros
            // An unrelated origin gets its own label, so the previous destination makes room for it.
            val next = slots.getOrNull(i + 1)?.let {
                (if (it.repositioned) it.start - timing.originLeadMicros else it.end - timing.labelLeadMicros) - timing.labelClearMicros
            }
            val until = minOf(from + timing.labelMaxMicros, next ?: Long.MAX_VALUE)
            val origin = if (i == 0) slot.start else if (slot.repositioned) slot.start - timing.originLeadMicros else null
            TravelFilmBeat(i, leg, slot.start, slot.end, slot.repositioned, from, until,
                origin?.let { it to minOf(from - timing.labelClearMicros, if (timing.originMaxMicros == Long.MAX_VALUE) Long.MAX_VALUE else it + timing.originMaxMicros) })
        }
        beats = readable(all)
        journeyEndMicros = beats.lastOrNull()?.endMicros ?: globeMicros
        finaleMicros = journeyEndMicros + timing.zoomOutMicros
        totalMicros = finaleMicros + timing.finaleMicros
        totalFrames = frames(FPS)
        countries = countrySpans()
    }

    /** Frames of the whole film at [fps]; the preview runs at [FPS]. */
    fun frames(fps: Int): Int = ((totalMicros * fps + 999_999) / 1_000_000).toInt()

    fun microsAt(frame: Int, fps: Int = FPS): Long = frame.coerceIn(0, frames(fps) - 1) * 1_000_000L / fps

    /** Keeps every label that can be read, and stretches labels over legs whose own window would only flash. */
    private fun readable(all: List<TravelFilmBeat>): List<TravelFilmBeat> {
        if (all.dropLast(1).none { it.labelEndMicros - it.labelStartMicros < timing.labelReadableMicros }) return all
        var free = 0L
        return all.map { beat ->
            val hidden = beat.labelStartMicros < free
            val end = maxOf(beat.labelEndMicros, beat.labelStartMicros + timing.labelReadableMicros)
            if (!hidden) free = end + timing.labelClearMicros
            beat.copy(labelEndMicros = if (hidden) beat.labelStartMicros else end, originLabelMicros = null)
        }
    }

    /** The leg being travelled, or the last one that arrived. Null before the first leg starts. */
    fun beatAt(micros: Long): TravelFilmBeat? {
        var low = 0
        var high = beats.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) / 2
            if (beats[mid].startMicros <= micros) { found = mid; low = mid + 1 } else high = mid - 1
        }
        return beats.getOrNull(found)
    }

    /** Destination label on screen at [micros]; the windows never overlap. */
    fun labelAt(micros: Long): TravelFilmBeat? {
        val current = beatAt(micros) ?: return null
        // A stretched label can outlive several short legs.
        for (i in current.index downTo 0) {
            val beat = beats[i]
            if (micros >= beat.labelStartMicros && micros < beat.labelEndMicros) return beat
            if (micros - beat.endMicros > timing.labelMaxMicros) return null
        }
        return null
    }

    fun countryAt(micros: Long): TravelFilmCountrySpan? {
        val at = countries.binarySearch { if (it.endMicros <= micros) -1 else if (it.startMicros > micros) 1 else 0 }
        return countries.getOrNull(at)
    }

    /** 0..1 fade for a window; full strength is reached and left within [TravelFilmTiming.labelFadeMicros]. */
    fun fade(micros: Long, start: Long, end: Long, fade: Long = timing.labelFadeMicros): Float {
        if (micros < start || micros >= end) return 0f
        val inside = minOf(micros - start, end - micros)
        return (inside.toFloat() / fade).coerceIn(0f, 1f)
    }

    private fun arrivalMicros(previous: TravelFilmLeg, leg: TravelFilmLeg, timing: TravelFilmTiming): Long = when {
        !continues(previous.to, leg.from, timing) -> timing.repositionMicros
        leg.kind.crossing != previous.kind.crossing -> timing.approachMicros
        else -> 0L
    }

    private fun continues(from: TravelFilmPoint, to: TravelFilmPoint, timing: TravelFilmTiming): Boolean =
        travelFilmGreatCircleKm(from, to)?.let { it <= timing.continuityKm } ?: false

    private fun countrySpans(): List<TravelFilmCountrySpan> {
        val spans = ArrayList<TravelFilmCountrySpan>()
        val first = beats.firstOrNull() ?: return spans
        if (first.leg.from.countryIdentity != null && names(first.leg.from)) {
            // On a flight of many seconds the origin is long out of the picture before the destination comes.
            spans += TravelFilmCountrySpan(first.leg.from, globeMicros, minOf(first.labelStartMicros, first.originLabelMicros?.second?.takeIf { timing.originMaxMicros < Long.MAX_VALUE } ?: Long.MAX_VALUE))
        }
        // Only a year of many hundreds of legs has windows too short to read; then a country seen before keeps the place of the next one.
        val seen = spans.mapNotNullTo(HashSet()) { it.point.countryIdentity }
        val arrived = beats.mapNotNullTo(HashSet(seen)) { it.leg.to.countryIdentity }
        val departures = ArrayList<TravelFilmCountrySpan>()
        val shown = ArrayList<TravelFilmBeat>()
        for (beat in beats) {
            val fresh = names(beat.leg.to) && beat.leg.to.countryIdentity?.let(seen::add) == true
            val before = shown.lastOrNull()
            if (before == null || fresh || beat === beats.last() || beat.labelStartMicros - before.labelStartMicros >= timing.countryReadableMicros) shown += beat
        }
        for ((i, beat) in shown.withIndex()) {
            val next = shown.getOrNull(i + 1)
            // A country that was reached off the film, by a train for example, is named where the next leg leaves it.
            val left = next?.leg?.from?.takeIf { names(it) && it.countryIdentity != null && it.countryIdentity !in arrived && it.countryIdentity != beat.leg.to.countryIdentity }
            left?.countryIdentity?.let(arrived::add)
            val until = next?.labelStartMicros ?: maxOf(beat.labelEndMicros, beats.last().labelEndMicros)
            val end = if (left == null || next == null) until else next.startMicros
            if (left != null && next != null) departures += TravelFilmCountrySpan(left, end, until)
            val target = beat.leg.to
            if (target.countryIdentity == null || !names(target)) continue
            val last = spans.lastOrNull()
            if (last != null && last.endMicros == beat.labelStartMicros && last.point.countryIdentity == target.countryIdentity) {
                spans[spans.lastIndex] = last.copy(endMicros = end)
            } else spans += TravelFilmCountrySpan(target, beat.labelStartMicros, end)
        }
        return (spans + departures).sortedBy { it.startMicros }
    }

    companion object {
        const val FPS = 60
        const val MAX_MICROS = 60_000_000L
    }
}
