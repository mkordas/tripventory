package io.tripventory.shared.autopilot

import kotlin.math.abs

/**
 * Single safe public projection for Tripventory Autopilot (R01 / AP18 / AP14 / AP17).
 *
 * Security invariants:
 * - Always derives forbidden sequence ranges and time windows from the **original unfiltered**
 *   segments (`segments.filter { it.isPrivate }`), plus [incognitoWindows] and [privacyZones].
 * - Drops any sample inside a private sequence range, private/incognito time window, or
 *   user-defined privacy zone.
 * - When [segments] is non-empty, drops any sample not assigned to a known non-private segment
 *   (NEVER falls back to [AutopilotMode.CAR] for a redacted or unassigned sample!).
 * - Breaks polylines into separate [PublicPolylineRun] entries across ANY private range,
 *   incognito window, dropped privacy-zone sample, segment switch, or sequence jump (> 20),
 *   so short (< 20) and long private gaps are NEVER bridged.
 * - Excludes private-zone / private-footprint discoveries before bounding-box framing so
 *   moving or renaming a private segment produces byte-identical public output.
 */
data class PublicPolylineRun(
    val mode: AutopilotMode,
    val segmentId: String?,
    val samples: List<AutopilotSample>,
    val gapBefore: Boolean
)

data class AutopilotPublicProjectionResult(
    val title: String,
    val runs: List<PublicPolylineRun>,
    val publicDiscoveries: List<ConfirmedDiscoveryFact>,
    val publicDistanceMeters: Double,
    val hasRedactedContent: Boolean
) {
    val allPublicSamples: List<AutopilotSample>
        get() = runs.flatMap { it.samples }
}

object AutopilotPublicProjection {
    private const val MAX_DIRECT_SEQ_GAP = 20L
    private const val MAX_DIRECT_TIME_GAP_MS = 240_000L
    private const val PUBLIC_PROXIMITY_DEG = 0.02

    fun build(
        title: String,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<ConfirmedDiscoveryFact>,
        privacyZones: List<LocalPrivacyZone> = emptyList(),
        incognitoWindows: List<LongRange> = emptyList()
    ): AutopilotPublicProjectionResult {
        val privateSegments = segments.filter { it.isPrivate }
        val publicSegments = segments.filterNot { it.isPrivate }.sortedBy { it.startSequenceNo }

        val privateSeqRanges = privateSegments.map { it.startSequenceNo..it.endSequenceNo }
        val privateTimeWindows = privateSegments.map { it.startEpochMillis..it.endEpochMillis } + incognitoWindows

        val sortedAll = samples.sortedBy { it.sequenceNo }
        val markedSequences = sortedAll.filter { it.discontinuityBefore }.map { it.sequenceNo }
        var markedIndex = 0
        val privateSamples = ArrayList<AutopilotSample>()
        val keptSamples = ArrayList<AutopilotSample>()

        val hasRedactionRules = privateSegments.isNotEmpty() || privacyZones.isNotEmpty() || incognitoWindows.isNotEmpty()
        val requireKnownPublicSegment = segments.isNotEmpty()

        for (s in sortedAll) {
            val inPrivateSeq = privateSeqRanges.any { s.sequenceNo in it }
            val inPrivateTime = privateTimeWindows.any { s.epochMillis in it }
            val inPrivacyZone = privacyZones.any { it.contains(s.latitude, s.longitude) }
            val ownerSeg = publicSegments.firstOrNull { s.sequenceNo in it.startSequenceNo..it.endSequenceNo }

            val dropForUnknownSegment = requireKnownPublicSegment && ownerSeg == null
            if (inPrivateSeq || inPrivateTime || inPrivacyZone || dropForUnknownSegment) {
                if (inPrivateSeq || inPrivateTime || inPrivacyZone) {
                    privateSamples += s
                }
                continue
            }
            keptSamples += s
        }

        val redactedSamples = privateSegments.isNotEmpty() ||
            privateSamples.isNotEmpty() ||
            incognitoWindows.isNotEmpty() ||
            (segments.isNotEmpty() && keptSamples.size < sortedAll.size)

        // Build contiguous public polyline runs with hard breaks across any hidden range/sample.
        val runs = ArrayList<PublicPolylineRun>()
        if (keptSamples.isNotEmpty()) {
            var currentSeg: AutopilotSegment? = publicSegments.firstOrNull { keptSamples[0].sequenceNo in it.startSequenceNo..it.endSequenceNo }
            var currentMode = currentSeg?.mode ?: AutopilotMode.UNKNOWN
            var currentRun = mutableListOf(keptSamples[0])
            var nextGapBefore = false

            for (i in 1 until keptSamples.size) {
                val prev = keptSamples[i - 1]
                val curr = keptSamples[i]
                val prevSeq = prev.sequenceNo
                val currSeq = curr.sequenceNo
                val prevMs = prev.epochMillis
                val currMs = curr.epochMillis

                val crossesPrivateSeq = privateSeqRanges.any { r -> prevSeq < r.first && currSeq > r.last }
                val crossesPrivateTime = privateTimeWindows.any { w -> prevMs < w.first && currMs > w.last }
                val crossesPrivateSample = privateSamples.any { ps -> ps.sequenceNo in (prevSeq + 1) until currSeq }
                val bigSeqGap = (currSeq - prevSeq) > MAX_DIRECT_SEQ_GAP
                // The recorder drops samples inside privacy zones before allocating a sequence.
                // Two adjacent public samples can therefore span a protected area. A conservative
                // metric ellipse includes every point within radius of their shortest route.
                val crossesZone = privacyZones.any { zone ->
                    zone.crossesEdge(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
                }
                val unobservedTime = currMs <= prevMs || currMs - prevMs > MAX_DIRECT_TIME_GAP_MS

                val currSeg = publicSegments.firstOrNull { currSeq in it.startSequenceNo..it.endSequenceNo }
                val segChanged = currSeg?.id != currentSeg?.id
                val modeChanged = (currSeg?.mode ?: AutopilotMode.UNKNOWN) != currentMode

                while (markedIndex < markedSequences.size && markedSequences[markedIndex] <= prevSeq) markedIndex++
                val crossesMarkedPoint = markedIndex < markedSequences.size && markedSequences[markedIndex] <= currSeq
                val hardGap = crossesMarkedPoint || crossesPrivateSeq || crossesPrivateTime || crossesPrivateSample ||
                    bigSeqGap || crossesZone || unobservedTime || curr.discontinuityBefore
                if (hardGap || segChanged || modeChanged) {
                    runs += PublicPolylineRun(
                        mode = currentMode,
                        segmentId = currentSeg?.id,
                        samples = currentRun,
                        gapBefore = nextGapBefore
                    )
                    currentSeg = currSeg
                    currentMode = currSeg?.mode ?: AutopilotMode.UNKNOWN
                    currentRun = mutableListOf(curr)
                    nextGapBefore = hardGap
                } else {
                    currentRun += curr
                }
            }
            runs += PublicPolylineRun(
                mode = currentMode,
                segmentId = currentSeg?.id,
                samples = currentRun,
                gapBefore = nextGapBefore
            )
        }

        val hasDiscontinuity = runs.any { it.gapBefore } || keptSamples.any { it.discontinuityBefore }
        val textRedaction = PrivacyRedactionEngine()
        // The private-time provenance of a discovery matters even if it is geographically
        // close to a public sample. Do not compare with hidden coordinates: moving a private
        // route must not change the public output. Unknown time is not proof of public origin.
        val publicDiscoveries = discoveries.filter { d ->
            if (!d.confirmed || d.isAirportOnly || !d.hasCoordinates) return@filter false
            if (!d.latitude.isFinite() || !d.longitude.isFinite() || (d.latitude == 0.0 && d.longitude == 0.0)) return@filter false
            if (privacyZones.any { it.contains(d.latitude, d.longitude) }) return@filter false
            val epoch = d.epochMillis
            if (privateTimeWindows.isNotEmpty() && (epoch == null || privateTimeWindows.any { epoch in it })) return@filter false
            if (!hasRedactionRules && !hasDiscontinuity) return@filter true
            if (hasDiscontinuity && epoch == null) return@filter false
            runs.any { run ->
                val samplesInRun = run.samples
                (epoch == null || epoch in samplesInRun.first().epochMillis..samplesInRun.last().epochMillis) &&
                    samplesInRun.any {
                        abs(it.latitude - d.latitude) < PUBLIC_PROXIMITY_DEG &&
                            abs(it.longitude - d.longitude) < PUBLIC_PROXIMITY_DEG
                    }
            }
        }.map { it.copy(name = textRedaction.redactText(it.name, privacyZones)) }

        // Raw segment totals include hidden portions. Export only the lengths of visible
        // run edges; never expose or sum the original unredacted segment metadata.
        val publicDistanceMeters = runs.sumOf { run ->
            run.samples.zipWithNext().sumOf { (a, b) ->
                AutopilotGeo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
                    .takeIf { it.isFinite() } ?: 0.0
            }
        }

        return AutopilotPublicProjectionResult(
            title = textRedaction.redactText(title, privacyZones),
            runs = runs,
            publicDiscoveries = publicDiscoveries,
            publicDistanceMeters = publicDistanceMeters,
            hasRedactedContent = redactedSamples || hasDiscontinuity
        )
    }
}
