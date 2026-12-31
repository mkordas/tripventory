package io.tripventory.shared.autopilot

/** Only connect consecutive measured fixes within one recording. Never draw the airport chord. */
internal fun isRecordedFlightEdge(a: AutopilotSample, b: AutopilotSample): Boolean {
    val dt = b.epochMillis - a.epochMillis
    if (a.sessionId != b.sessionId || a.accountId != b.accountId || b.discontinuityBefore ||
        b.sequenceNo != a.sequenceNo + 1 || dt !in 1L..240_000L) return false
    if (!validFix(a) || !validFix(b)) return false
    val distance = AutopilotGeo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
    return distance.isFinite() && distance <= dt * 0.38 + a.accuracyMeters + b.accuracyMeters
}

private fun validFix(fix: AutopilotSample): Boolean =
    fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0 && fix.accuracyMeters in 0.0..100.0

/** A view of the existing durable GPS log. Only the redacted projection may supply geometry. */
data class RecordedFlightTrack(
    val key: String,
    val flightId: String?,
    val runs: List<PublicPolylineRun>
) {
    val distanceMeters = runs.sumOf { run ->
        run.samples.zipWithNext().sumOf { (a, b) ->
            AutopilotGeo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        }
    }
    val fixes = runs.flatMap { it.samples }
    val peakAltitudeMeters = fixes.mapNotNull { it.altitudeMeters?.takeIf { m -> m.isFinite() } }.maxOrNull()
    val peakSpeedKmh = fixes.mapNotNull { it.speedMps?.takeIf { v -> v in 0.0..380.0 } }.maxOrNull()?.times(3.6)
}

fun recordedFlightTracks(
    segments: List<AutopilotSegment>,
    projection: AutopilotPublicProjectionResult
): List<RecordedFlightTrack> {
    val air = segments.filter { it.mode == AutopilotMode.PLANE && !it.isPrivate }.associateBy { it.id }
    val groups = linkedMapOf<Pair<String, String?>, MutableList<PublicPolylineRun>>()
    for (run in projection.runs) {
        if (run.mode != AutopilotMode.PLANE) continue
        val seg = air[run.segmentId ?: continue] ?: continue
        val flight = seg.linkedFlightId?.takeIf { it.isNotBlank() }
        val key = seg.tripId + "/" + (flight?.let { "flight/$it" } ?: "gps/${seg.startSequenceNo}")
        val points = mutableListOf<AutopilotSample>()
        fun flush() {
            if (points.size >= 2) {
                val parts = groups.getOrPut(key to flight) { mutableListOf() }
                parts += run.copy(samples = points.toList(), gapBefore = parts.isNotEmpty() || run.gapBefore)
            }
            points.clear()
        }
        for (fix in run.samples) {
            if (fix.sessionId != seg.tripId || !validFix(fix) ||
                fix.sequenceNo !in seg.startSequenceNo..seg.endSequenceNo ||
                fix.epochMillis !in seg.startEpochMillis..seg.endEpochMillis) {
                flush()
                continue
            }
            if (points.isNotEmpty() && !isRecordedFlightEdge(points.last(), fix)) flush()
            points += fix
        }
        flush()
    }
    return groups.map { (id, parts) -> RecordedFlightTrack(id.first, id.second, parts) }
}
