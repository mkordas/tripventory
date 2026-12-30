package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable

/**
 * Local privacy zones, Incognito mode, and transitive redaction engine (AP18).
 *
 * Strictly complies with OD-07 / OD-08 / OD-60:
 * - Privacy zones are ALWAYS user-defined locally (NEVER auto-detected Home/Work, NEVER read from OD-60 Travel Base).
 * - Incognito halts capture and visit credit; never draws a straight line across a hidden zone.
 * - Transitive redaction strips coordinates inside privacy zones across map, thumbnails, video, exports, and links.
 */

@Serializable
enum class IncognitoPreset(val label: String, val durationMillis: Long?) {
    MIN_15("15 min", 15 * 60_000L),
    HOUR_1("1 h", 60 * 60_000L),
    END_OF_DAY("End of day", null)
}

@Serializable
data class LocalPrivacyZone(
    val id: String,
    /** Optional user-typed local label ("Home", "Work", or custom). Never uploaded or logged. */
    val localLabel: String,
    val centerLat: Double,
    val centerLon: Double,
    val radiusMeters: Double,
    val hideStartAndEnd: Boolean = true
) {
    override fun toString(): String = "LocalPrivacyZone(id=$id, radius=${radiusMeters.toInt()}m)"

    /** Conservative metric bound for any shortest observed edge touching a protected zone.
     * An actual intersection implies d(a, center) + d(b, center) <= d(a, b) + 2r.
     * Uncertain/nonfinite geometry must never be treated as a safe observed edge. */
    fun crossesEdge(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Boolean {
        val edge = AutopilotGeo.distanceMeters(fromLat, fromLon, toLat, toLon)
        val from = AutopilotGeo.distanceMeters(fromLat, fromLon, centerLat, centerLon)
        val to = AutopilotGeo.distanceMeters(toLat, toLon, centerLat, centerLon)
        return !edge.isFinite() || !from.isFinite() || !to.isFinite() ||
            from + to <= edge + 2.0 * radiusMeters
    }

    fun contains(lat: Double, lon: Double): Boolean {
        val d = AutopilotGeo.distanceMeters(centerLat, centerLon, lat, lon)
        return d.isFinite() && d <= radiusMeters
    }
}

@Serializable
data class RedactedTrackPoint(
    val sampleId: String,
    val epochMillis: Long,
    val latitude: Double?,
    val longitude: Double?,
    val hidden: Boolean
)

class PrivacyRedactionEngine {
    /**
     * Redact samples inside any user-defined [zones], during [hiddenRangesMs], or inside [trimStartMeters]/[trimEndMeters].
     * Hidden samples break the polyline (null coordinates) so no straight line ever bridges across a protected zone.
     */
    fun redactTrack(
        samples: List<AutopilotSample>,
        zones: List<LocalPrivacyZone>,
        hiddenRangesMs: List<LongRange> = emptyList(),
        trimStartMeters: Double = 0.0,
        trimEndMeters: Double = 0.0
    ): List<RedactedTrackPoint> {
        if (samples.isEmpty()) return emptyList()
        val ordered = samples.sortedWith(compareBy<AutopilotSample> { it.epochMillis }.thenBy { it.sequenceNo })
        val first = ordered.first()
        val last = ordered.last()

        return ordered.map { s ->
            val inZone = zones.any { it.contains(s.latitude, s.longitude) }
            val inRange = hiddenRangesMs.any { s.epochMillis in it }
            val inStartTrim = trimStartMeters > 0.0 && AutopilotGeo.distanceMeters(first.latitude, first.longitude, s.latitude, s.longitude) <= trimStartMeters
            val inEndTrim = trimEndMeters > 0.0 && AutopilotGeo.distanceMeters(last.latitude, last.longitude, s.latitude, s.longitude) <= trimEndMeters
            val hidden = inZone || inRange || inStartTrim || inEndTrim
            RedactedTrackPoint(
                sampleId = s.sampleId,
                epochMillis = s.epochMillis,
                latitude = if (hidden) null else s.latitude,
                longitude = if (hidden) null else s.longitude,
                hidden = hidden
            )
        }
    }

    /** Check whether a filename, caption, or share label leaks any user-defined local zone label. */
    fun redactText(input: String, zones: List<LocalPrivacyZone>): String {
        var out = input
        for (zone in zones) {
            val label = zone.localLabel.trim()
            if (label.length >= 2) {
                out = out.replace(Regex(Regex.escape(label), RegexOption.IGNORE_CASE), "[private]")
            }
        }
        return out
    }

    /** Build a safe QR payload containing ONLY an opaque share token reference (ZERO location data). */
    fun buildSafeQrPayload(opaqueToken: String): String {
        val token = opaqueToken.trim()
        require(SAFE_QR_TOKEN.matches(token)) {
            "QR payload must contain only an opaque share token"
        }
        return "https://tripventory.app/#/together/$token"
    }

    private val SAFE_QR_TOKEN = Regex("^[A-Za-z0-9_-]{8,128}$")

    /** Compute local Incognito expiry timestamp for the chosen preset. */
    fun incognitoExpiryMs(preset: IncognitoPreset, nowMs: Long, endOfLocalDayMs: Long): Long =
        preset.durationMillis?.let { nowMs + it } ?: maxOf(nowMs + 60_000L, endOfLocalDayMs)
}
