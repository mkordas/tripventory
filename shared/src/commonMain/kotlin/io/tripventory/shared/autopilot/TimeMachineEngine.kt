package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.round

/**
 * Time Machine & Cinematic Trip Replay engine (AP14).
 *
 * - Synchronizes position, transport, altitude, distance, local time, discoveries, and gap uncertainty.
 * - NEVER interpolates across private or hidden-zone gaps.
 * - Exports redacted `tripventory.autopilot-reel.v1` JSON (15s/30s/60s, 9:16/1:1/16:9) compatible with
 *   desktop `runMotionHost` FFmpeg rendering (no GPL binary bundled; TV-547 stays open).
 */

@Serializable
enum class ReelDurationPreset(val seconds: Int, val fps: Int) {
    REEL_15S(15, 30),
    STORY_30S(30, 30),
    FILM_60S(60, 60)
}

@Serializable
enum class ReelAspectRatio(val width: Int, val height: Int, val label: String) {
    PORTRAIT_9_16(1080, 1920, "9:16"),
    SQUARE_1_1(1080, 1080, "1:1"),
    LANDSCAPE_16_9(1920, 1080, "16:9")
}

@Serializable
data class TimeMachineFrame(
    val progress: Double, // 0.0..1.0
    val epochMillis: Long,
    val localDate: String,
    val zoneId: String,
    val activeSegmentId: String?,
    val mode: AutopilotMode,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Double?,
    val cumulativeDistanceKm: Double,
    val inPrivateGap: Boolean,
    val inSignalGap: Boolean,
    val discoveriesSoFar: List<String>,
    val activeDiscoveryTitle: String?
)

@Serializable
data class RedactedReelWaypoint(
    val progress: Double,
    val mode: String,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Double?,
    val gap: Boolean
)

@Serializable
data class AutopilotReelExportManifest(
    val schema: String = "tripventory.autopilot-reel.v1",
    val title: String,
    val durationSeconds: Int,
    val fps: Int,
    val aspectRatio: String,
    val width: Int,
    val height: Int,
    val privacyRedacted: Boolean = true,
    val containsRawCoordinates: Boolean = false,
    val totalDistanceKm: Double,
    val highlightTitle: String?,
    val highlightScore: Double?,
    val waypoints: List<RedactedReelWaypoint>,
    val attribution: String = "© Tripventory · Atlas vector outlines"
)

class TimeMachineEngine {
    /** Evaluate deterministic replay frame at [progress] in 0..1 without interpolating across private gaps. */
    fun frameAt(
        progress: Double,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<Pair<Long, String>> = emptyList()
    ): TimeMachineFrame {
        val p = progress.coerceIn(0.0, 1.0)
        if (segments.isEmpty()) {
            return TimeMachineFrame(p, 0L, "", "UTC", null, AutopilotMode.UNKNOWN, null, null, null, 0.0, false, true, emptyList(), null)
        }
        val orderedSegs = segments.sortedBy { it.startEpochMillis }
        val startMs = orderedSegs.first().startEpochMillis
        val endMs = orderedSegs.last().endEpochMillis.coerceAtLeast(startMs + 1L)
        val t = startMs + ((endMs - startMs) * p).toLong()

        val activeSeg = orderedSegs.firstOrNull { t in it.startEpochMillis..it.endEpochMillis }
            ?: orderedSegs.lastOrNull { it.endEpochMillis <= t }
            ?: orderedSegs.first()

        val cumDistM = orderedSegs.filter { !it.isPrivate }.sumOf { seg ->
            when {
                seg.endEpochMillis <= t -> seg.distanceMeters
                seg.startEpochMillis >= t -> 0.0
                else -> {
                    val f = (t - seg.startEpochMillis).toDouble() / (seg.endEpochMillis - seg.startEpochMillis).coerceAtLeast(1L)
                    seg.distanceMeters * f.coerceIn(0.0, 1.0)
                }
            }
        }
        val soFar = discoveries.filter { it.first <= t }.map { it.second }
        val activeDisc = discoveries.firstOrNull { kotlin.math.abs(it.first - t) <= 90_000L }?.second

        if (activeSeg.isPrivate) {
            return TimeMachineFrame(
                progress = p,
                epochMillis = t,
                localDate = activeSeg.startLocalDate,
                zoneId = activeSeg.startZoneId,
                activeSegmentId = activeSeg.id,
                mode = AutopilotMode.UNKNOWN,
                latitude = null,
                longitude = null,
                altitudeMeters = null,
                cumulativeDistanceKm = round(cumDistM / 10.0) / 100.0,
                inPrivateGap = true,
                inSignalGap = false,
                discoveriesSoFar = soFar,
                activeDiscoveryTitle = null
            )
        }

        val orderedSamples = samples.filter { it.epochMillis in activeSeg.startEpochMillis..activeSeg.endEpochMillis }
            .sortedBy { it.epochMillis }
        val before = orderedSamples.lastOrNull { it.epochMillis <= t }
        val after = orderedSamples.firstOrNull { it.epochMillis >= t }
        val signalGap = before != null && after != null && (after.epochMillis - before.epochMillis) > 300_000L

        val (lat, lon, alt) = when {
            signalGap -> Triple(null, null, null)
            before != null && after != null && after.epochMillis > before.epochMillis -> {
                val f = (t - before.epochMillis).toDouble() / (after.epochMillis - before.epochMillis)
                val dLon = AutopilotGeo.normalizeLonDelta(before.longitude, after.longitude)
                val interpLon = normalizeLongitude(before.longitude + dLon * f)
                val interpAlt = if (before.altitudeMeters != null && after.altitudeMeters != null) {
                    before.altitudeMeters + (after.altitudeMeters - before.altitudeMeters) * f
                } else {
                    before.altitudeMeters ?: after.altitudeMeters
                }
                Triple(before.latitude + (after.latitude - before.latitude) * f, interpLon, interpAlt)
            }
            before != null -> Triple(before.latitude, before.longitude, before.altitudeMeters)
            after != null -> Triple(after.latitude, after.longitude, after.altitudeMeters)
            else -> Triple(null, null, null)
        }

        return TimeMachineFrame(
            progress = p,
            epochMillis = t,
            localDate = before?.localDate ?: activeSeg.startLocalDate,
            zoneId = before?.zoneId ?: activeSeg.startZoneId,
            activeSegmentId = activeSeg.id,
            mode = activeSeg.mode,
            latitude = lat,
            longitude = lon,
            altitudeMeters = alt,
            cumulativeDistanceKm = round(cumDistM / 10.0) / 100.0,
            inPrivateGap = false,
            inSignalGap = signalGap,
            discoveriesSoFar = soFar,
            activeDiscoveryTitle = activeDisc
        )
    }

    /** Build redacted reel export manifest (default privacy redaction strips private segments & trims coords). */
    fun buildReelManifest(
        title: String,
        preset: ReelDurationPreset,
        aspect: ReelAspectRatio,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        highlightTitle: String? = null,
        highlightScore: Double? = null,
        redactPrivate: Boolean = true,
        sampleCount: Int = 60
    ): AutopilotReelExportManifest {
        val visibleSegments = if (redactPrivate) segments.filterNot { it.isPrivate } else segments
        val totalKm = round(visibleSegments.sumOf { it.distanceMeters } / 10.0) / 100.0
        val count = sampleCount.coerceIn(10, 240)
        val waypoints = (0 until count).map { i ->
            val p = if (count <= 1) 0.0 else i.toDouble() / (count - 1).toDouble()
            val frame = frameAt(p, segments, samples)
            if (redactPrivate && frame.inPrivateGap) {
                RedactedReelWaypoint(p, "REDACTED", null, null, null, gap = true)
            } else {
                // Coarsen coordinates to ~100m precision in redacted export to avoid leaking exact addresses.
                val safeLat = frame.latitude?.let { if (redactPrivate) round(it * 1_000.0) / 1_000.0 else it }
                val safeLon = frame.longitude?.let { if (redactPrivate) round(it * 1_000.0) / 1_000.0 else it }
                RedactedReelWaypoint(
                    progress = round(p * 10_000.0) / 10_000.0,
                    mode = frame.mode.name,
                    latitude = safeLat,
                    longitude = safeLon,
                    altitudeMeters = frame.altitudeMeters?.let { round(it) },
                    gap = frame.inSignalGap || frame.inPrivateGap
                )
            }
        }
        return AutopilotReelExportManifest(
            title = title,
            durationSeconds = preset.seconds,
            fps = preset.fps,
            aspectRatio = aspect.label,
            width = aspect.width,
            height = aspect.height,
            privacyRedacted = redactPrivate,
            containsRawCoordinates = !redactPrivate,
            totalDistanceKm = totalKm,
            highlightTitle = highlightTitle,
            highlightScore = highlightScore,
            waypoints = waypoints
        )
    }

    fun encodeManifestJson(manifest: AutopilotReelExportManifest): String =
        Json { prettyPrint = false; encodeDefaults = true }.encodeToString(AutopilotReelExportManifest.serializer(), manifest)

    private fun normalizeLongitude(lon: Double): Double {
        var x = lon
        while (x > 180.0) x -= 360.0
        while (x < -180.0) x += 360.0
        return x
    }
}
