package io.tripventory.shared.autopilot

import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.TravelMode
import kotlinx.serialization.Serializable

/**
 * Core canonical models for Tripventory Autopilot (AP01–AP05).
 * Pure KMP, coordinate-safe where required, preserving honest provenance and independent opt-in consents.
 */

@Serializable
enum class AutopilotProfile(
    val baseIntervalMs: Long,
    val movingIntervalMs: Long,
    val minDistanceM: Float,
    val stationaryHeartbeatMs: Long,
    val maxAccuracyM: Double
) {
    /** Default balanced mode for road trips, city breaks, flights, and mixed travel. */
    SMART(
        baseIntervalMs = 15_000L,
        movingIntervalMs = 5_000L,
        minDistanceM = 8f,
        stationaryHeartbeatMs = 45_000L,
        maxAccuracyM = 35.0
    ),

    /** High-detail mode for via ferrata, ski days, and ridge trekking. */
    PRECISION(
        baseIntervalMs = 5_000L,
        movingIntervalMs = 2_000L,
        minDistanceM = 4f,
        stationaryHeartbeatMs = 20_000L,
        maxAccuracyM = 20.0
    ),

    /** Low-power mode for multi-day offline expeditions and long transfers. */
    BATTERY_SAVER(
        baseIntervalMs = 45_000L,
        movingIntervalMs = 15_000L,
        minDistanceM = 20f,
        stationaryHeartbeatMs = 90_000L,
        maxAccuracyM = 50.0
    )
}

/** What the user asked Autopilot to do (kept strictly separate from observed system state). */
@Serializable
enum class AutopilotIntent {
    OFF,
    ARMED,
    RECORDING,
    PAUSED,
    INCOGNITO,
    FINISHING
}

/** Observed runtime state of the recorder state machine. */
@Serializable
enum class AutopilotSystemState {
    IDLE,
    ARMED,
    MOVING,
    ACTIVE,
    STATIONARY,
    POI_DWELL,
    IN_FLIGHT,
    PAUSED,
    INCOGNITO,
    SIGNAL_LOST,
    PERMISSION_REVOKED,
    RECOVERING,
    FINISHING,
    FINISHED
}

/** Explicit epistemic provenance distinguishing observed facts from inferred/planned/reconstructed data. */
@Serializable
enum class FactProvenance {
    OBSERVED,
    INFERRED,
    PLANNED,
    RECONSTRUCTED,
    UNKNOWN,
    MANUAL_OVERRIDE
}

/** Granular, independent consents (AP02 / OD-37 / OD-40). Consent to one never implies another. */
@Serializable
data class AutopilotConsentMatrix(
    val foregroundAutoVisits: Boolean = false,
    val backgroundTravelMode: Boolean = false,
    val exactTrackRecording: Boolean = false,
    val cloudTrackSync: Boolean = false,
    val liveSharing: Boolean = false,
    val smartAlerts: Boolean = false,
    val landingDetection: Boolean = false,
    val travelModeDurationDays: Int? = 7,
    val travelModeExpiresAtMs: Long? = null,
    val consentedAtMs: Long? = null,
    val revokedAtMs: Long? = null,
    val consentEpochRevision: Long = 0L
) {
    val anyActive: Boolean
        get() = revokedAtMs == null && (foregroundAutoVisits || backgroundTravelMode || exactTrackRecording || landingDetection)

    fun isTravelModeActiveAt(nowMs: Long): Boolean {
        if (!backgroundTravelMode || revokedAtMs != null) return false
        val expiry = travelModeExpiresAtMs ?: return true
        return nowMs < expiry
    }

    fun permitsExactTrackSync(): Boolean = exactTrackRecording && cloudTrackSync && revokedAtMs == null
    fun permitsAutoVisitReceipt(): Boolean = (foregroundAutoVisits || backgroundTravelMode) && revokedAtMs == null
    fun permitsAlerts(): Boolean = smartAlerts && revokedAtMs == null
}

/** Independent kill switches / feature flags (AP20 / TV-889). */
@Serializable
data class AutopilotFeatureFlags(
    val recordingEnabled: Boolean = true,
    /** Production auto-visit remains OFF by default until TV-825/TV-889 approval. */
    val autoVisitEnabled: Boolean = false,
    val smartFlightSplitEnabled: Boolean = true,
    val smartAlertsEnabled: Boolean = true,
    val travelTogetherEnabled: Boolean = true,
    val profileOverrides: Map<String, Boolean> = emptyMap(),
    val rulesVersion: String = RULES_VERSION
) {
    fun isAutoProfileAllowed(platform: String, profileId: String): Boolean {
        if (!autoVisitEnabled) return false
        profileOverrides["$platform:$profileId"]?.let { return it }
        profileOverrides[profileId]?.let { return it }
        return profileOverrides[platform] ?: true
    }

    companion object {
        const val RULES_VERSION = "autopilot-rules-v1"
    }
}

/** Fine-grained transport classification (15 modes + UNKNOWN/IDLE/TRANSFER). */
@Serializable
enum class AutopilotMode {
    WALK,
    RUN,
    TREKKING,
    BICYCLE,
    CAR,
    MOTORCYCLE,
    BUS,
    TRAIN,
    METRO,
    FERRY,
    BOAT,
    PLANE,
    HELICOPTER,
    CABLE_CAR,
    SKI,
    TRANSFER,
    IDLE,
    UNKNOWN;

    /** Lossless compatible mapping to existing Tripventory [TravelMode]. */
    fun toTravelMode(): TravelMode = when (this) {
        WALK, RUN -> TravelMode.WALKING
        TREKKING -> TravelMode.HIKING
        BICYCLE -> TravelMode.BICYCLE
        CAR -> TravelMode.CAR
        MOTORCYCLE -> TravelMode.MOTORCYCLE
        BUS -> TravelMode.BUS
        TRAIN, METRO -> TravelMode.TRAIN
        FERRY, BOAT -> TravelMode.FERRY
        PLANE -> TravelMode.OTHER
        HELICOPTER -> TravelMode.HELICOPTER
        CABLE_CAR, SKI -> TravelMode.OTHER
        TRANSFER, IDLE, UNKNOWN -> TravelMode.UNKNOWN
    }

    /** Lossless compatible mapping to existing Tripventory [ActivityKind]. */
    fun toActivityKind(): ActivityKind = when (this) {
        PLANE -> ActivityKind.FLIGHT
        WALK, RUN -> ActivityKind.WALKING
        TREKKING -> ActivityKind.TREKKING
        BICYCLE -> ActivityKind.CYCLING
        CAR -> ActivityKind.CAR_TRIP
        MOTORCYCLE -> ActivityKind.MOTORCYCLE
        BUS -> ActivityKind.BUS_RIDE
        TRAIN, METRO -> ActivityKind.TRAIN_RIDE
        FERRY, BOAT -> ActivityKind.FERRY_RIDE
        HELICOPTER -> ActivityKind.HELICOPTER_RIDE
        IDLE, TRANSFER -> ActivityKind.STOP
        CABLE_CAR, SKI -> ActivityKind.OTHER_TRANSPORT
        UNKNOWN -> ActivityKind.UNKNOWN_TRANSPORT
    }

    val isWaterMode: Boolean get() = this == FERRY || this == BOAT
    val isAirMode: Boolean get() = this == PLANE || this == HELICOPTER
    val isFootMode: Boolean get() = this == WALK || this == RUN || this == TREKKING
    val isGroundVehicle: Boolean get() = this == CAR || this == MOTORCYCLE || this == BUS || this == TRAIN || this == METRO
}

/** High-level activity pattern inferred over one or more segments (AP04). */
@Serializable
enum class AutopilotActivityLabel {
    ROAD_TRIP,
    TREKKING,
    VIA_FERRATA,
    SKI_DAY,
    ISLAND_HOPPING,
    SAFARI,
    CITY_BREAK,
    SCENIC_FLIGHT,
    MOUNTAIN_PASS,
    FERRY_CROSSING,
    CABLE_CAR_RIDE,
    SUNRISE_HIKE
}

/** Rich on-device telemetry sample. Never logged with raw coordinates! */
@Serializable
data class AutopilotSample(
    val sampleId: String,
    val sessionId: String,
    val accountId: String,
    val sequenceNo: Long,
    val epochMillis: Long,
    val zoneId: String,
    val localDate: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val altitudeAccuracyMeters: Double? = null,
    val speedMps: Double? = null,
    val headingDeg: Double? = null,
    val stepDelta: Int? = null,
    val isMock: Boolean = false,
    val isStationaryHeartbeat: Boolean = false,
    val batteryPercent: Int? = null,
    val thermalElevated: Boolean = false,
    val networkOnline: Boolean = true,
    val airplaneMode: Boolean = false,
    val source: String = "GPS",
    /** Public point starts a new observed run; contains no private position or timestamp. */
    val discontinuityBefore: Boolean = false
) {
    override fun toString(): String =
        "AutopilotSample(id=$sampleId, seq=$sequenceNo, t=$epochMillis, acc=${accuracyMeters.toInt()}m, mock=$isMock, hb=$isStationaryHeartbeat)"
}

/** Canonical confidence band governing auto-classification vs suggestion vs unknown. */
@Serializable
enum class ConfidenceBand { HIGH, MEDIUM, LOW }

@Serializable
data class ModeClassification(
    val mode: AutopilotMode,
    val confidence: Double,
    val band: ConfidenceBand,
    val reason: String,
    val suggestedAlternative: AutopilotMode? = null,
    val rulesVersion: String = AutopilotFeatureFlags.RULES_VERSION
)

/** One classified segment inside a Trip (optional child, never replaces independent Flight rows). */
@Serializable
data class AutopilotSegment(
    val id: String,
    val tripId: String,
    val mode: AutopilotMode,
    val confidence: Double,
    val reason: String,
    val rulesVersion: String = AutopilotFeatureFlags.RULES_VERSION,
    val provenance: FactProvenance = FactProvenance.INFERRED,
    val activityLabel: AutopilotActivityLabel? = null,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val startZoneId: String,
    val endZoneId: String,
    val startLocalDate: String,
    val endLocalDate: String,
    val startSequenceNo: Long,
    val endSequenceNo: Long,
    val distanceMeters: Double,
    val elevationGainMeters: Double = 0.0,
    val linkedFlightId: String? = null,
    val isPrivate: Boolean = false,
    val isTransit: Boolean = false,
    val manualOverride: Boolean = false,
    val suggestedMode: AutopilotMode? = null
) {
    val durationMillis: Long get() = (endEpochMillis - startEpochMillis).coerceAtLeast(0L)
}

/** Context signals available deterministically on-device without querying external networks. */
@Serializable
data class GeoContextHint(
    val nearAirportIata: String? = null,
    val distanceToAirportM: Double? = null,
    val nearFerryPortId: String? = null,
    val distanceToFerryPortM: Double? = null,
    val pairedFerryDestinationPortId: String? = null,
    val nearRailLine: Boolean = false,
    val nearMetroStation: Boolean = false,
    val onRoadCorridor: Boolean = false,
    val onWaterSurface: Boolean = false,
    val onBridgeOrTunnel: Boolean = false,
    val onTrailOrViaFerrata: Boolean = false,
    val onCableCarCorridor: Boolean = false,
    val onSkiSlope: Boolean = false,
    val nearPoiDistanceM: Double? = null,
    val urbanDensityHigh: Boolean = false,
    val activeFlightMatchId: String? = null,
    val inProtectedSafariPark: Boolean = false,
    val isLocalNight: Boolean = false
)

@Serializable
data class AutopilotTransition(
    val from: AutopilotSystemState,
    val to: AutopilotSystemState,
    val reason: String,
    val atEpochMillis: Long
)

@Serializable
data class AdaptiveSamplingPlan(
    val intervalMs: Long,
    val minDistanceM: Float,
    val stationaryHeartbeatMs: Long,
    val highAccuracy: Boolean,
    val gpsSuspended: Boolean,
    val reason: String
)

/** Diagnostic snapshot with zero raw coordinates or tokens. */
@Serializable
data class AutopilotDiagnostics(
    val sessionId: String,
    val intent: AutopilotIntent,
    val systemState: AutopilotSystemState,
    val profile: AutopilotProfile,
    val lastGoodFixAtMs: Long? = null,
    val lastAccuracyMeters: Double? = null,
    val durablePointCount: Long = 0L,
    val pendingSyncCount: Long = 0L,
    val lastProblem: String? = null,
    val correctiveAction: String? = null,
    val samplePlan: AdaptiveSamplingPlan? = null,
    val recentTransitions: List<AutopilotTransition> = emptyList()
)

/** Shared pure geospatial helpers (haversine, bearing, antimeridian delta). */
object AutopilotGeo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (!lat1.isFinite() || !lon1.isFinite() || !lat2.isFinite() || !lon2.isFinite()) return Double.NaN
        val phi1 = lat1 * kotlin.math.PI / 180.0
        val phi2 = lat2 * kotlin.math.PI / 180.0
        val dPhi = (lat2 - lat1) * kotlin.math.PI / 180.0
        var dLon = lon2 - lon1
        while (dLon > 180.0) dLon -= 360.0
        while (dLon < -180.0) dLon += 360.0
        val dLambda = dLon * kotlin.math.PI / 180.0
        val a = kotlin.math.sin(dPhi / 2) * kotlin.math.sin(dPhi / 2) +
            kotlin.math.cos(phi1) * kotlin.math.cos(phi2) *
            kotlin.math.sin(dLambda / 2) * kotlin.math.sin(dLambda / 2)
        return 2.0 * EARTH_RADIUS_M * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt((1.0 - a).coerceAtLeast(0.0)))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = lat1 * kotlin.math.PI / 180.0
        val phi2 = lat2 * kotlin.math.PI / 180.0
        var dLon = lon2 - lon1
        while (dLon > 180.0) dLon -= 360.0
        while (dLon < -180.0) dLon += 360.0
        val dLambda = dLon * kotlin.math.PI / 180.0
        val y = kotlin.math.sin(dLambda) * kotlin.math.cos(phi2)
        val x = kotlin.math.cos(phi1) * kotlin.math.sin(phi2) -
            kotlin.math.sin(phi1) * kotlin.math.cos(phi2) * kotlin.math.cos(dLambda)
        return (kotlin.math.atan2(y, x) * 180.0 / kotlin.math.PI + 360.0) % 360.0
    }

    fun headingDeltaDegrees(a: Double, b: Double): Double {
        var d = (b - a) % 360.0
        if (d > 180.0) d -= 360.0
        if (d < -180.0) d += 360.0
        return kotlin.math.abs(d)
    }

    fun normalizeLonDelta(lon1: Double, lon2: Double): Double {
        var d = lon2 - lon1
        while (d > 180.0) d -= 360.0
        while (d < -180.0) d += 360.0
        return d
    }

    /** Distance from a point to a great-circle/local segment (meters) for cross-track calculations. */
    fun pointToSegmentMeters(
        lat: Double,
        lon: Double,
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Double {
        val segLen = distanceMeters(lat1, lon1, lat2, lon2)
        if (!segLen.isFinite() || segLen < 1.0) return distanceMeters(lat, lon, lat1, lon1)
        val cosLat = kotlin.math.cos(((lat1 + lat2) / 2.0) * kotlin.math.PI / 180.0).coerceAtLeast(0.05)
        val mPerDegLat = 111_320.0
        val mPerDegLon = 111_320.0 * cosLat
        val ax = 0.0
        val ay = 0.0
        val bx = normalizeLonDelta(lon1, lon2) * mPerDegLon
        val by = (lat2 - lat1) * mPerDegLat
        val px = normalizeLonDelta(lon1, lon) * mPerDegLon
        val py = (lat - lat1) * mPerDegLat
        val t = (((px - ax) * (bx - ax) + (py - ay) * (by - ay)) / (bx * bx + by * by)).coerceIn(0.0, 1.0)
        val dx = px - (ax + t * (bx - ax))
        val dy = py - (ay + t * (by - ay))
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
