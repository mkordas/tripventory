package io.tripventory.shared.domain.timeline

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Writes invented Timeline exports in Google's format. The public example and the tests go through the real reader with
 * them, so nothing but the traveller is pretended. No place, time or identifier comes from a real person.
 */
class TimelineSynthetic(private val offsetMinutes: Int = 60) {
    private class Row(val start: Long, val json: String)
    private val rows = mutableListOf<Row>()
    private val raw = mutableListOf<String>()
    var offset = offsetMinutes

    private fun two(n: Int) = n.toString().padStart(2, '0')
    fun stamp(epoch: Long, zone: Int = offset): String {
        val local = epoch + zone * 60L
        val date = kotlinx.datetime.LocalDate.fromEpochDays(local.floorDiv(TimelineMoment.DAY).toInt())
        val s = local.mod(TimelineMoment.DAY).toInt()
        val sign = if (zone < 0) "-" else "+"
        val z = kotlin.math.abs(zone)
        return "$date" + "T${two(s / 3600)}:${two(s / 60 % 60)}:${two(s % 60)}.000$sign${two(z / 60)}:${two(z % 60)}"
    }

    private fun degrees(v: Double): String = ((v * 1e7).toLong() / 1e7).toString()
    private fun spot(lat: Double, lon: Double) = "${degrees(lat)}°, ${degrees(lon)}°"

    fun visit(at: Long, minutes: Int, lat: Double, lon: Double, label: String = "UNKNOWN", probability: Double = .9, id: String = "synthetic", level: Int = 0) {
        rows += Row(at, """{"startTime":"${stamp(at)}","endTime":"${stamp(at + minutes * 60L)}","visit":{"hierarchyLevel":$level,"probability":$probability,"topCandidate":{"placeId":"$id","semanticType":"$label","probability":0.7,"placeLocation":{"latLng":"${spot(lat, lon)}"}}}}""")
    }

    fun move(at: Long, minutes: Int, type: String, from: Pair<Double, Double>, to: Pair<Double, Double>, probability: Double = .9, endOffset: Int = offset) {
        rows += Row(at, """{"startTime":"${stamp(at)}","endTime":"${stamp(at + minutes * 60L, endOffset)}","activity":{"start":{"latLng":"${spot(from.first, from.second)}"},"end":{"latLng":"${spot(to.first, to.second)}"},"distanceMeters":${TimelineGeo.meters(from.first, from.second, to.first, to.second)},"probability":1,"topCandidate":{"type":"$type","probability":$probability}}}""")
    }

    fun path(points: List<Triple<Long, Double, Double>>) {
        if (points.isEmpty()) return
        rows += Row(points.first().first, """{"startTime":"${stamp(points.first().first)}","endTime":"${stamp(points.last().first)}","timelinePath":[${points.joinToString(",") { (t, a, b) -> """{"point":"${spot(a, b)}","time":"${stamp(t)}"}""" }}]}""")
    }

    /** A recorded way that bends a little, as real ones do. */
    fun trail(at: Long, minutes: Int, from: Pair<Double, Double>, to: Pair<Double, Double>, bend: Double = .12, every: Int = 2) = path((0..minutes / every).map { i ->
        val t = i.toDouble() * every / minutes
        val across = (sin(t * PI) + .35 * sin(t * PI * 3.0) + .12 * cos(t * 19)) * bend
        Triple(at + i * every * 60L, from.first + (to.first - from.first) * t + (to.second - from.second) * across * sin(t * PI), from.second + (to.second - from.second) * t - (to.first - from.first) * across * sin(t * PI))
    })

    fun memory(at: Long, until: Long) { rows += Row(at, """{"startTime":"${stamp(at)}","endTime":"${stamp(until)}","timelineMemory":{"trip":{"distanceFromOriginKms":100,"destinations":[{"identifier":{"placeId":"synthetic"}}]}}}""") }
    fun position(at: Long, lat: Double, lon: Double, accuracy: Int = 12) { raw += """{"position":{"LatLng":"${spot(lat, lon)}","accuracyMeters":$accuracy,"altitudeMeters":100.0,"source":"GPS","timestamp":"${stamp(at)}","speedMetersPerSecond":0.5}}""" }
    fun noise(json: String) { raw += json }

    /** The whole export in small pieces, so a large one never has to exist as one text. */
    fun pieces(rawFirst: Boolean = false): Sequence<String> = sequence {
        suspend fun SequenceScope<String>.list(name: String, items: List<String>) {
            yield("\"$name\": [")
            items.forEachIndexed { i, r -> yield(if (i == 0) "\n$r" else ",\n$r") }
            yield("]")
        }
        val segments = rows.sortedBy { it.start }.map { it.json }
        yield("{\n")
        if (rawFirst) { list("rawSignals", raw); yield(",\n"); list("semanticSegments", segments) } else { list("semanticSegments", segments); yield(",\n"); list("rawSignals", raw) }
        yield(",\n\"userLocationProfile\": {\"persona\": {\"note\": \"synthetic \\\"semanticSegments\\\": [\"}}}")
    }

    fun text(rawFirst: Boolean = false): String = pieces(rawFirst).joinToString("")
    fun file(rawFirst: Boolean = false): TimelineFile = TimelineDecoder().apply { pieces(rawFirst).forEach { feed(it.encodeToByteArray()) } }.finish()

    companion object {
        fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0, offsetMinutes: Int = 60): Long =
            kotlinx.datetime.LocalDate(year, month, day).toEpochDays().toLong() * TimelineMoment.DAY + hour * 3600L + minute * 60L - offsetMinutes * 60L
    }
}

/** The public example: one invented year, with what the film can do in it. */
object TimelineDemo {
    private val home = 51.7700 to 19.4600
    // A public example must still have a real private work routine, but that
    // routine must not cover the exported airport arcs. The old synthetic work
    // point was within the buffered Łódź–Innsbruck arc and correctly hid it.
    private val work = 51.8300 to 19.4600

    fun export(): TimelineSynthetic = TimelineSynthetic(60).apply {
        fun day(m: Int, d: Int, h: Int = 10, min: Int = 0) = TimelineSynthetic.at(2026, m, d, h, min, offset)
        /** Nights and mornings in one place. */
        fun stay(m: Int, d: Int, h: Int, hours: Int, at: Pair<Double, Double>) = visit(day(m, d, h), hours * 60, at.first, at.second)
        fun fly(m: Int, d: Int, h: Int, minutes: Int, from: Pair<Double, Double>, to: Pair<Double, Double>) = move(day(m, d, h), minutes, "FLYING", from, to)
        // Ordinary weeks, which the film must leave alone.
        val away = setOf(7, 8, 15, 16, 17, 23, 24, 31, 32, 33, 36, 37, 41, 42, 47)
        for (week in 0..51) if (week !in away) for (d in 0..1) {
            val start = TimelineSynthetic.at(2026, 1, 1, 8, 0, offset) + (week * 7 + d) * TimelineMoment.DAY
            visit(start - 9 * 3600, 530, home.first, home.second, "INFERRED_HOME")
            move(start, 25, "IN_PASSENGER_VEHICLE", home, work)
            visit(start + 1800, 470, work.first, work.second, "INFERRED_WORK")
        }
        // February: the mountains.
        fly(2, 20, 7, 105, 51.72 to 19.40, 47.26 to 11.35)
        stay(2, 20, 12, 40, 47.2640 to 11.3950)
        move(day(2, 22, 10), 50, "SKIING", 47.205 to 11.370, 47.225 to 11.385); trail(day(2, 22, 10), 50, 47.205 to 11.370, 47.225 to 11.385, .5)
        stay(2, 22, 13, 20, 47.2660 to 11.3930)
        fly(2, 24, 15, 105, 47.26 to 11.35, 51.72 to 19.40)
        // April: a train straight to the ferry, and a bicycle on the island.
        offset = 120
        fly(4, 18, 8, 150, 51.72 to 19.40, 41.80 to 12.25)
        stay(4, 18, 13, 42, 41.8925 to 12.4850)
        move(day(4, 20, 8), 75, "IN_TRAIN", 41.9010 to 12.5010, 40.8530 to 14.2720)
        move(day(4, 20, 9, 20), 25, "WALKING", 40.8530 to 14.2720, 40.8420 to 14.2600)
        move(day(4, 20, 9, 55), 600, "IN_FERRY", 40.8420 to 14.2600, 38.1290 to 13.3680)
        move(day(4, 20, 20, 5), 35, "CYCLING", 38.1290 to 13.3680, 38.1150 to 13.3620)
        stay(4, 20, 21, 38, 38.1157 to 13.3615)
        stay(4, 22, 14, 44, 37.5021 to 15.0873)
        fly(4, 24, 14, 175, 37.467 to 15.066, 51.72 to 19.40)
        memory(day(4, 18), day(4, 24))
        // June: five countries by rail in a week.
        fly(6, 6, 8, 115, 51.72 to 19.40, 52.31 to 4.76)
        stay(6, 6, 12, 44, 52.3730 to 4.8920)
        move(day(6, 8, 9), 115, "IN_TRAIN", 52.3790 to 4.9000, 50.8360 to 4.3360); stay(6, 8, 12, 28, 50.8467 to 4.3525)
        move(day(6, 9, 17), 190, "IN_TRAIN", 50.8360 to 4.3360, 49.6000 to 6.1340); stay(6, 9, 21, 36, 49.6117 to 6.1319)
        move(day(6, 11, 10), 130, "IN_TRAIN", 49.6000 to 6.1340, 48.8770 to 2.3590); stay(6, 11, 13, 46, 48.8566 to 2.3522)
        move(day(6, 12, 15), 24, "IN_SUBWAY", 48.8600 to 2.3470, 48.8840 to 2.3220)
        fly(6, 13, 14, 140, 49.01 to 2.55, 51.72 to 19.40)
        // August: islands.
        offset = 180
        fly(8, 8, 7, 160, 51.72 to 19.40, 37.94 to 23.95)
        stay(8, 8, 12, 42, 37.9800 to 23.7270)
        move(day(8, 10, 7), 460, "IN_FERRY", 37.9420 to 23.6460, 36.3880 to 25.4290)
        stay(8, 10, 16, 64, 36.4170 to 25.4320)
        move(day(8, 12, 9), 190, "WALKING", 36.4200 to 25.4310, 36.4610 to 25.3760, .8); trail(day(8, 12, 9), 190, 36.4200 to 25.4310, 36.4610 to 25.3760, .25)
        move(day(8, 13, 9), 130, "IN_FERRY", 36.3880 to 25.4290, 35.3460 to 25.1430); trail(day(8, 13, 9), 130, 36.3880 to 25.4290, 35.3460 to 25.1430, .1)
        stay(8, 13, 13, 70, 35.3387 to 25.1442)
        move(day(8, 16, 12), 35, "IN_BUS", 35.3390 to 25.1400, 35.2980 to 25.1630)
        fly(8, 17, 9, 190, 35.34 to 25.18, 51.72 to 19.40)
        memory(day(8, 8), day(8, 17))
        // September: far away, by air and by road.
        offset = 120
        // The distant airport lies outside the home radius. Real recorded home
        // boundaries separate this trip from the preceding private work routine.
        visit(day(9, 12, 3), 120, home.first, home.second, "INFERRED_HOME")
        fly(9, 12, 8, 690, 52.17 to 20.97, -22.48 to 17.47)
        stay(9, 12, 21, 38, -22.5597 to 17.0832)
        move(day(9, 14, 12), 270, "IN_PASSENGER_VEHICLE", -22.5597 to 17.0832, -22.6792 to 14.5266); trail(day(9, 14, 12), 270, -22.5597 to 17.0832, -22.6792 to 14.5266, .12)
        stay(9, 14, 18, 62, -22.6792 to 14.5266)
        fly(9, 17, 10, 130, -22.98 to 14.64, -33.97 to 18.60)
        stay(9, 17, 14, 64, -33.9249 to 18.4241)
        fly(9, 20, 8, 590, -33.97 to 18.60, 25.27 to 51.61)
        fly(9, 20, 20, 340, 25.27 to 51.61, 52.17 to 20.97)
        visit(day(9, 21, 6), 600, home.first, home.second, "INFERRED_HOME")
        // October: back in Rome.
        offset = 120
        fly(10, 16, 8, 150, 51.72 to 19.40, 41.80 to 12.25)
        stay(10, 16, 13, 66, 41.8902 to 12.4922)
        fly(10, 19, 11, 150, 41.80 to 12.25, 51.72 to 19.40)
        // November: the north.
        offset = 0
        move(day(11, 24, 7), 255, "FLYING", 51.72 to 19.40, 63.99 to -22.62, endOffset = 0)
        for ((d, h, hours) in listOf(Triple(24, 14, 40), Triple(27, 12, 20))) visit(day(11, d, h), hours * 60, 64.1466, -21.9426)
        visit(day(11, 26, 9), 200, 64.2559, -21.1300)
        fly(11, 28, 11, 250, 63.99 to -22.62, 51.72 to 19.40)
    }
}
