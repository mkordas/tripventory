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
    val publicSegments: List<AutopilotSegment>,
    val publicDiscoveries: List<ConfirmedDiscoveryFact>,
    val publicDistanceMeters: Double,
    val hasRedactedContent: Boolean
) {
    val allPublicSamples: List<AutopilotSample>
        get() = runs.flatMap { it.samples }
}

object AutopilotPublicProjection {
    private const val MAX_DIRECT_SEQ_GAP = 20L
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

        val hasRedactedContent = privateSegments.isNotEmpty() ||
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

                val currSeg = publicSegments.firstOrNull { currSeq in it.startSequenceNo..it.endSequenceNo }
                val segChanged = currSeg?.id != currentSeg?.id
                val modeChanged = (currSeg?.mode ?: AutopilotMode.UNKNOWN) != currentMode

                val hardGap = crossesPrivateSeq || crossesPrivateTime || crossesPrivateSample || bigSeqGap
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

        // Filter discoveries strictly so no private-zone or private-segment POI leaks or alters framing.
        val publicDiscoveries = discoveries.filter { d ->
            if (!d.confirmed || d.isAirportOnly || !d.hasCoordinates) return@filter false
            if (!d.latitude.isFinite() || !d.longitude.isFinite() || (d.latitude == 0.0 && d.longitude == 0.0)) return@filter false
            if (privacyZones.any { it.contains(d.latitude, d.longitude) }) return@filter false
            if (!hasRedactionRules) return@filter true
            if (keptSamples.isEmpty()) return@filter false
            val nearestPublic = keptSamples.minOfOrNull {
                AutopilotGeo.distanceMeters(it.latitude, it.longitude, d.latitude, d.longitude)
            } ?: Double.POSITIVE_INFINITY
            val nearestPrivate = privateSamples.minOfOrNull {
                AutopilotGeo.distanceMeters(it.latitude, it.longitude, d.latitude, d.longitude)
            } ?: Double.POSITIVE_INFINITY
            val nearPublic = keptSamples.any {
                abs(it.latitude - d.latitude) < PUBLIC_PROXIMITY_DEG && abs(it.longitude - d.longitude) < PUBLIC_PROXIMITY_DEG
            }
            nearPublic && nearestPublic <= nearestPrivate
        }

        val publicDistanceMeters = publicSegments.sumOf { it.distanceMeters }

        return AutopilotPublicProjectionResult(
            title = title,
            runs = runs,
            publicSegments = publicSegments,
            publicDiscoveries = publicDiscoveries,
            publicDistanceMeters = publicDistanceMeters,
            hasRedactedContent = hasRedactedContent
        )
    }
}
