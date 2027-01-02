package io.tripventory.shared.domain.timeline

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Thrown inside the decoder for one record; the reason is counted and the file goes on. */
private class Rejected(val why: TimelineReject) : Exception()

/**
 * The one set of rules for reading Google Timeline: Android and iOS on-device exports, the older Takeout objects and the
 * location list. The film, the review and the server's file importer all use it.
 */
class TimelineDecoder(private val semanticRecordLimit: Int = TimelineInputLimits.MAX_SEMANTIC_RECORDS) {
    init { require(semanticRecordLimit in 1..TimelineInputLimits.MAX_SEMANTIC_RECORDS) }

    private val visits = mutableListOf<TimelineVisitRecord>()
    private val moves = mutableListOf<TimelineMoveRecord>()
    private val samples = TimelineSamples()
    private val trips = mutableListOf<TimelineTripHint>()
    private val rejected = mutableMapOf<TimelineReject, Int>()
    private var records = 0
    private val stream = TimelineStream(::record) { countRecord(); reject(TimelineReject.OVERSIZED) }

    val bytes: Long get() = stream.bytes
    fun feed(chunk: ByteArray, size: Int = chunk.size) = stream.feed(chunk, size)

    fun finish(): TimelineFile {
        stream.end()
        if (TimelineSection.LIST in stream.sections && records > 0 && visits.isEmpty() && moves.isEmpty() && samples.size == 0 && trips.isEmpty()) {
            throw TimelineReadException(TimelineProblem.NOT_TIMELINE)
        }
        return TimelineFile(visits, moves, samples, trips, rejected.toMap(), records, bytes, stream.sections.toSet())
    }

    private fun reject(why: TimelineReject) { rejected[why] = (rejected[why] ?: 0) + 1 }

    private fun countRecord() {
        if (++records > TimelineInputLimits.MAX_STREAM_RECORDS) throw TimelineReadException(TimelineProblem.TOO_LARGE)
    }

    private fun checkSemanticLimit() {
        if (visits.size + moves.size + trips.size >= semanticRecordLimit) throw TimelineReadException(TimelineProblem.TOO_LARGE)
    }

    private fun record(section: TimelineSection, text: String) {
        countRecord()
        val row = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: SerializationException) { null } ?: return reject(TimelineReject.UNREADABLE)
        try {
            when (section) {
                TimelineSection.LOCATIONS -> location(row)
                TimelineSection.RAW -> raw(row)
                TimelineSection.OBJECTS -> takeout(row)
                else -> segment(row)
            }
        } catch (e: Rejected) { reject(e.why) }
    }

    private fun segment(row: JsonObject) {
        if ("placeVisit" in row || "activitySegment" in row) return takeout(row)
        val visit = row.child("visit"); val activity = row.child("activity"); val memory = row.child("timelineMemory")
        val path = row["timelinePath"]
        if (visit == null && activity == null && memory == null && path == null) throw Rejected(TimelineReject.UNKNOWN)
        val start = moment(row["startTime"], row.zone("startTimeTimezoneUtcOffsetMinutes")) ?: throw Rejected(TimelineReject.NO_TIME)
        val end = moment(row["endTime"], row.zone("endTimeTimezoneUtcOffsetMinutes")) ?: start
        if (end.epoch < start.epoch) throw Rejected(TimelineReject.BACKWARDS)
        when {
            visit != null -> {
                val top = visit.child("topCandidate") ?: throw Rejected(TimelineReject.NO_PLACE)
                val (lat, lon) = place(top["placeLocation"] ?: top["location"])
                checkSemanticLimit()
                visits += TimelineVisitRecord(
                    start, end, lat, lon, top.text("placeId") ?: top.text("placeID"), top.text("semanticType"), top.text("name"),
                    visit.number("probability"), visit.number("hierarchyLevel")?.toInt() ?: 0,
                )
            }
            activity != null -> {
                val top = activity.child("topCandidate")
                val (a, b) = place(activity["start"]); val (c, d) = place(activity["end"])
                checkSemanticLimit()
                moves += TimelineMoveRecord(start, end, a, b, c, d, TimelineMode.of(top?.text("type")), top?.number("probability"))
            }
            memory != null -> { checkSemanticLimit(); trips += TimelineTripHint(start, end) }
            path != null -> (path as? JsonArray ?: throw Rejected(TimelineReject.UNKNOWN)).forEach { element ->
                // One bad point does not take the rest of the path with it.
                try {
                    val point = element as? JsonObject ?: throw Rejected(TimelineReject.UNREADABLE)
                    val (lat, lon) = place(point["point"])
                    val at = point["time"]?.let { moment(it, start.offset) }
                        ?: point.number("durationMinutesOffsetFromStartTime")?.let { minutes ->
                            val seconds = minutes * 60.0
                            if (!seconds.isFinite() || seconds < 0 || seconds > (end.epoch-start.epoch).toDouble()) throw Rejected(TimelineReject.BAD_TIME)
                            TimelineMoment(start.epoch + seconds.toLong(), start.offset)
                        }
                        ?: throw Rejected(TimelineReject.NO_TIME)
                    if (at.epoch !in start.epoch..end.epoch) throw Rejected(TimelineReject.BAD_TIME)
                    samples.add(at, lat, lon, null)
                } catch (e: Rejected) { reject(e.why) }
            }
        }
    }

    private fun raw(row: JsonObject) {
        val p = row.child("position") ?: return
        val (lat, lon) = place(p["LatLng"] ?: p["latLng"] ?: p["point"])
        val at = moment(p["timestamp"] ?: p["time"], null) ?: throw Rejected(TimelineReject.NO_TIME)
        samples.add(at, lat, lon, p.number("accuracyMeters") ?: p.number("accuracy"))
    }

    private fun location(row: JsonObject) {
        val (lat, lon) = place(row)
        val at = moment(row["timestamp"] ?: row["timestampMs"], null) ?: throw Rejected(TimelineReject.NO_TIME)
        samples.add(at, lat, lon, row.number("accuracy"))
    }

    private fun takeout(row: JsonObject) {
        row.child("placeVisit")?.let { visit ->
            takeoutVisit(visit, 0)
            return
        }
        val move = row.child("activitySegment") ?: throw Rejected(TimelineReject.UNKNOWN)
        val (start, end) = duration(move)
        val (a, b) = place(move["startLocation"]); val (c, d) = place(move["endLocation"])
        val best = (move["activities"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.maxByOrNull { it.number("probability") ?: 0.0 }
        checkSemanticLimit()
        moves += TimelineMoveRecord(start, end, a, b, c, d, TimelineMode.of(move.text("activityType") ?: best?.text("activityType")),
            best?.number("probability")?.let { if (it > 1) it / 100 else it } ?: when (move.text("confidence")) { "HIGH" -> 0.9; "MEDIUM" -> 0.6; "LOW" -> 0.3; else -> null })
        (move.child("simplifiedRawPath")?.get("points") as? JsonArray)?.forEach { element ->
            val p = element as? JsonObject ?: return@forEach
            try {
                val (lat, lon) = place(p)
                moment(p["timestamp"] ?: p["timestampMs"], start.offset)?.let { samples.add(it, lat, lon, p.number("accuracyMeters")) }
            } catch (e: Rejected) { reject(e.why) }
        }
    }

    private fun takeoutVisit(visit: JsonObject, level: Int) {
        val (start, end) = duration(visit)
        val at = visit.child("location") ?: throw Rejected(TimelineReject.NO_PLACE)
        val (lat, lon) = place(at)
        checkSemanticLimit()
        visits += TimelineVisitRecord(start, end, lat, lon, at.text("placeId"), at.text("semanticType"), at.text("name"),
            (visit.number("visitConfidence") ?: at.number("locationConfidence"))?.div(100), level)
        (visit["childVisits"] as? JsonArray)?.forEach { child ->
            if (child is JsonObject && level < 4) try { takeoutVisit(child, level + 1) } catch (e: Rejected) { reject(e.why) }
        }
    }

    private fun duration(row: JsonObject): Pair<TimelineMoment, TimelineMoment> {
        val d = row.child("duration") ?: throw Rejected(TimelineReject.NO_TIME)
        val start = moment(d["startTimestamp"] ?: d["startTimestampMs"], null) ?: throw Rejected(TimelineReject.NO_TIME)
        val end = moment(d["endTimestamp"] ?: d["endTimestampMs"], null) ?: start
        if (end.epoch < start.epoch) throw Rejected(TimelineReject.BACKWARDS)
        return start to end
    }

    private fun moment(value: JsonElement?, zone: Int?): TimelineMoment? {
        val text = (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val at = text.toLongOrNull()?.let { TimelineMoment(if (it > 100_000_000_000L) it / 1000 else it, zone) } ?: TimelineMoment.parse(text, zone)
        // Before 2000 or after 2100 is a broken clock, not a journey.
        return at?.takeIf { it.epoch in 946_684_800L..4_102_444_800L } ?: throw Rejected(TimelineReject.BAD_TIME)
    }

    private fun place(value: JsonElement?): Pair<Double, Double> = coordinates(value) ?: throw Rejected(if (value == null) TimelineReject.NO_PLACE else TimelineReject.BAD_PLACE)

    companion object {
        /** `geo:1.0,2.0`, `1.0°, 2.0°`, a latLng object or E7 numbers. */
        fun coordinates(value: JsonElement?): Pair<Double, Double>? {
            val text = when (value) {
                is JsonPrimitive -> value.contentOrNull
                is JsonObject -> value.text("latLng") ?: value.text("LatLng") ?: run {
                    fun axis(name: String, short: String) = value.number(name) ?: (value.number(name + "E7") ?: value.number(short + "E7"))?.let { raw ->
                        // Old exports wrote some negative E7 numbers as unsigned 32 bit.
                        (if (raw > 1_800_000_000.0) raw - 4_294_967_296.0 else raw) / 1e7
                    }
                    return valid(axis("latitude", "lat") ?: return null, axis("longitude", "lng") ?: return null)
                }
                else -> null
            } ?: return null
            val parts = text.removePrefix("geo:").substringBefore(';').replace("°", "").split(',')
            if (parts.size < 2) return null
            return valid(parts[0].trim().toDoubleOrNull() ?: return null, parts[1].trim().toDoubleOrNull() ?: return null)
        }

        private fun valid(lat: Double, lon: Double): Pair<Double, Double>? =
            if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) lat to lon else null
    }
}

private fun JsonObject.child(key: String) = this[key] as? JsonObject
private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }
private fun JsonObject.zone(key: String) = number(key)?.toInt()?.takeIf { it in -18 * 60..18 * 60 }?.times(60)
