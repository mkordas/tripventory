package io.tripventory.shared.autopilot

/**
 * Deterministic Autopilot state machine and adaptive sampling planner (AP02, AP03).
 *
 * Design guarantees:
 * - Strictly separates user [AutopilotIntent] from observed [AutopilotSystemState].
 * - Single sensor owner per account session; late callbacks from stale sessions/accounts are dropped.
 * - Hysteresis prevents rapid flicker between MOVING/ACTIVE/STATIONARY/POI_DWELL/SIGNAL_LOST.
 * - Stationary heartbeat ensures dwell detection works despite OS 10m distance filters.
 * - Deduplicates sample IDs without double-counting.
 */
class AutopilotStateMachine(
    val sessionId: String,
    val accountId: String,
    initialProfile: AutopilotProfile = AutopilotProfile.SMART,
    private val maxHistory: Int = 64
) {
    var profile: AutopilotProfile = initialProfile
        private set

    var intent: AutopilotIntent = AutopilotIntent.OFF
        private set

    var state: AutopilotSystemState = AutopilotSystemState.IDLE
        private set

    var durablePointCount: Long = 0L
        private set

    var pendingSyncCount: Long = 0L
        private set

    var lastGoodFixAtMs: Long? = null
        private set

    var lastAccuracyMeters: Double? = null
        private set

    var lastProblem: String? = null
        private set

    var correctiveAction: String? = null
        private set

    var incognitoUntilMs: Long? = null
        private set

    private var lastSample: AutopilotSample? = null
    private var stationarySinceMs: Long? = null
    private var movingStreak: Int = 0
    private var stationaryStreak: Int = 0
    private var inFlightFlag: Boolean = false
    private var permissionRevokedFlag: Boolean = false
    private var gpsDisabledFlag: Boolean = false
    private var activePoiDwell: Boolean = false
    private val seenSampleIds = LinkedHashSet<String>()
    private val transitions = ArrayDeque<AutopilotTransition>()

    fun recentTransitions(): List<AutopilotTransition> = transitions.toList()

    /** Change recording profile live without losing any durable points. */
    fun setProfile(newProfile: AutopilotProfile, atMs: Long) {
        profile = newProfile
        recordTransition(state, state, "PROFILE_CHANGED:${newProfile.name}", atMs)
    }

    fun arm(atMs: Long) {
        intent = AutopilotIntent.ARMED
        lastProblem = null
        correctiveAction = null
        if (permissionRevokedFlag) {
            transitionTo(AutopilotSystemState.PERMISSION_REVOKED, "PERMISSION_MISSING", atMs)
        } else {
            transitionTo(AutopilotSystemState.ARMED, "USER_ARMED", atMs)
        }
    }

    fun startRecording(atMs: Long) {
        if (permissionRevokedFlag) {
            intent = AutopilotIntent.PAUSED
            lastProblem = "LOCATION_PERMISSION_REVOKED"
            correctiveAction = "GRANT_LOCATION_PERMISSION"
            transitionTo(AutopilotSystemState.PERMISSION_REVOKED, "START_BLOCKED_NO_PERMISSION", atMs)
            return
        }
        if (gpsDisabledFlag) {
            intent = AutopilotIntent.PAUSED
            lastProblem = "GPS_DISABLED"
            correctiveAction = "ENABLE_GPS"
            transitionTo(AutopilotSystemState.SIGNAL_LOST, "START_BLOCKED_GPS_DISABLED", atMs)
            return
        }
        intent = AutopilotIntent.RECORDING
        lastProblem = null
        correctiveAction = null
        incognitoUntilMs = null
        val target = if (state == AutopilotSystemState.SIGNAL_LOST || state == AutopilotSystemState.PERMISSION_REVOKED) {
            AutopilotSystemState.RECOVERING
        } else {
            AutopilotSystemState.ACTIVE
        }
        transitionTo(target, "USER_STARTED_OR_RESUMED", atMs)
    }

    fun pause(reason: String = "USER_PAUSED", atMs: Long) {
        intent = AutopilotIntent.PAUSED
        activePoiDwell = false
        transitionTo(AutopilotSystemState.PAUSED, reason, atMs)
    }

    fun enterIncognito(untilEpochMillis: Long?, atMs: Long) {
        intent = AutopilotIntent.INCOGNITO
        incognitoUntilMs = untilEpochMillis
        activePoiDwell = false
        transitionTo(AutopilotSystemState.INCOGNITO, "INCOGNITO_ON", atMs)
    }

    fun exitIncognito(atMs: Long, resumeRecording: Boolean = true) {
        incognitoUntilMs = null
        if (resumeRecording) {
            startRecording(atMs)
        } else {
            arm(atMs)
        }
    }

    fun beginFinish(atMs: Long) {
        intent = AutopilotIntent.FINISHING
        transitionTo(AutopilotSystemState.FINISHING, "FINISH_REQUESTED", atMs)
    }

    fun completeFinish(atMs: Long) {
        intent = AutopilotIntent.OFF
        activePoiDwell = false
        inFlightFlag = false
        transitionTo(AutopilotSystemState.FINISHED, "FINISH_COMPLETE", atMs)
    }

    fun stopAndTurnOff(atMs: Long, reason: String = "USER_OFF") {
        intent = AutopilotIntent.OFF
        activePoiDwell = false
        inFlightFlag = false
        incognitoUntilMs = null
        lastProblem = null
        correctiveAction = null
        transitionTo(AutopilotSystemState.IDLE, reason, atMs)
    }

    fun onPermissionRevoked(atMs: Long) {
        permissionRevokedFlag = true
        intent = AutopilotIntent.PAUSED
        lastProblem = "LOCATION_PERMISSION_REVOKED"
        correctiveAction = "GRANT_LOCATION_PERMISSION"
        transitionTo(AutopilotSystemState.PERMISSION_REVOKED, "OS_PERMISSION_REVOKED", atMs)
    }

    fun onPermissionRestored(atMs: Long) {
        permissionRevokedFlag = false
        if (lastProblem == "LOCATION_PERMISSION_REVOKED") {
            lastProblem = null
            correctiveAction = null
        }
        if (state == AutopilotSystemState.PERMISSION_REVOKED) {
            transitionTo(AutopilotSystemState.PAUSED, "PERMISSION_RESTORED_AWAITING_RESUME", atMs)
        }
    }

    fun onGpsDisabled(atMs: Long) {
        gpsDisabledFlag = true
        intent = AutopilotIntent.PAUSED
        lastProblem = "GPS_DISABLED"
        correctiveAction = "ENABLE_GPS"
        transitionTo(AutopilotSystemState.SIGNAL_LOST, "GPS_PROVIDER_DISABLED", atMs)
    }

    fun onGpsEnabled(atMs: Long) {
        gpsDisabledFlag = false
        if (lastProblem == "GPS_DISABLED") {
            lastProblem = null
            correctiveAction = null
        }
        if (state == AutopilotSystemState.SIGNAL_LOST && intent == AutopilotIntent.RECORDING) {
            transitionTo(AutopilotSystemState.RECOVERING, "GPS_PROVIDER_ENABLED", atMs)
        }
    }

    fun setFlightDetected(inFlight: Boolean, atMs: Long) {
        inFlightFlag = inFlight
        if (intent != AutopilotIntent.RECORDING && intent != AutopilotIntent.ARMED) return
        if (inFlight) {
            transitionTo(AutopilotSystemState.IN_FLIGHT, "IN_FLIGHT_MODE", atMs)
        } else if (state == AutopilotSystemState.IN_FLIGHT) {
            transitionTo(AutopilotSystemState.RECOVERING, "FLIGHT_ENDED", atMs)
        }
    }

    fun setPoiDwell(active: Boolean, atMs: Long) {
        activePoiDwell = active
        if (intent != AutopilotIntent.RECORDING) return
        if (active && (state == AutopilotSystemState.STATIONARY || state == AutopilotSystemState.ACTIVE)) {
            transitionTo(AutopilotSystemState.POI_DWELL, "POI_DWELL_STARTED", atMs)
        } else if (!active && state == AutopilotSystemState.POI_DWELL) {
            transitionTo(AutopilotSystemState.STATIONARY, "POI_DWELL_ENDED", atMs)
        }
    }

    fun updateSyncCounts(durablePoints: Long, pendingSync: Long) {
        durablePointCount = maxOf(durablePointCount, durablePoints)
        pendingSyncCount = pendingSync.coerceAtLeast(0L)
    }

    fun incrementDurablePoint() {
        durablePointCount += 1L
    }

    /**
     * Evaluate an incoming sample with strict session/account scoping and deduplication.
     * Returns true if the sample is accepted for recording/dwell processing.
     */
    fun onSample(sample: AutopilotSample, context: GeoContextHint = GeoContextHint()): Boolean {
        if (sample.sessionId != sessionId || sample.accountId != accountId) return false
        incognitoUntilMs?.let { until ->
            if (sample.epochMillis >= until) {
                exitIncognito(sample.epochMillis, resumeRecording = true)
            }
        }
        if (intent == AutopilotIntent.OFF || intent == AutopilotIntent.PAUSED ||
            intent == AutopilotIntent.INCOGNITO || intent == AutopilotIntent.FINISHING
        ) {
            return false
        }
        if (permissionRevokedFlag) return false
        if (!seenSampleIds.add(sample.sampleId)) return false
        if (seenSampleIds.size > MAX_SEEN_IDS) {
            val first = seenSampleIds.iterator().next()
            seenSampleIds.remove(first)
        }

        val prev = lastSample.takeUnless { sample.discontinuityBefore }
        val speed = sample.speedMps ?: prev?.let {
            val dt = (sample.epochMillis - it.epochMillis) / 1000.0
            if (dt > 0.5) AutopilotGeo.distanceMeters(it.latitude, it.longitude, sample.latitude, sample.longitude) / dt else 0.0
        } ?: 0.0

        val isGoodFix = sample.accuracyMeters.isFinite() && sample.accuracyMeters <= profile.maxAccuracyM * 2.0
        if (isGoodFix) {
            lastGoodFixAtMs = sample.epochMillis
            lastAccuracyMeters = sample.accuracyMeters
            if (lastProblem == "SIGNAL_LOST") {
                lastProblem = null
                correctiveAction = null
            }
        }
        lastSample = sample

        if (inFlightFlag) {
            transitionTo(AutopilotSystemState.IN_FLIGHT, "IN_FLIGHT_FIX", sample.epochMillis)
            return true
        }

        val isMovingNow = !sample.isStationaryHeartbeat && speed >= MOVING_SPEED_THRESHOLD_MPS
        if (isMovingNow) {
            movingStreak += 1
            stationaryStreak = 0
            stationarySinceMs = null
            if (state == AutopilotSystemState.ARMED || state == AutopilotSystemState.RECOVERING) {
                transitionTo(AutopilotSystemState.MOVING, "MOTION_DETECTED", sample.epochMillis)
            } else if (movingStreak >= ACTIVE_HYSTERESIS_SAMPLES &&
                state in setOf(AutopilotSystemState.MOVING, AutopilotSystemState.STATIONARY, AutopilotSystemState.POI_DWELL, AutopilotSystemState.SIGNAL_LOST)
            ) {
                activePoiDwell = false
                transitionTo(AutopilotSystemState.ACTIVE, "SUSTAINED_MOTION", sample.epochMillis)
            }
        } else {
            stationaryStreak += 1
            movingStreak = 0
            if (stationarySinceMs == null) stationarySinceMs = sample.epochMillis
            val stationaryMs = sample.epochMillis - (stationarySinceMs ?: sample.epochMillis)
            if (stationaryStreak >= STATIONARY_HYSTERESIS_SAMPLES && stationaryMs >= STATIONARY_HYSTERESIS_MS) {
                val target = if (activePoiDwell) AutopilotSystemState.POI_DWELL else AutopilotSystemState.STATIONARY
                if (state != target && intent == AutopilotIntent.RECORDING) {
                    transitionTo(target, "STATIONARY_HYSTERESIS", sample.epochMillis)
                }
            } else if (context.nearPoiDistanceM != null && context.nearPoiDistanceM <= 120.0 && state == AutopilotSystemState.STATIONARY) {
                activePoiDwell = true
                transitionTo(AutopilotSystemState.POI_DWELL, "NEAR_POI_STATIONARY", sample.epochMillis)
            }
        }
        return true
    }

    /** Check timeout-based signal loss without emitting synthetic fixes. */
    fun onTick(nowMs: Long) {
        incognitoUntilMs?.let { until ->
            if (nowMs >= until) {
                exitIncognito(nowMs, resumeRecording = true)
            }
        }
        if (intent != AutopilotIntent.RECORDING) return
        val last = lastGoodFixAtMs ?: return
        val silenceMs = nowMs - last
        if (silenceMs >= SIGNAL_LOST_TIMEOUT_MS &&
            state != AutopilotSystemState.SIGNAL_LOST &&
            state != AutopilotSystemState.IN_FLIGHT &&
            state != AutopilotSystemState.PERMISSION_REVOKED
        ) {
            lastProblem = "SIGNAL_LOST"
            correctiveAction = "CHECK_SKY_VIEW"
            transitionTo(AutopilotSystemState.SIGNAL_LOST, "FIX_TIMEOUT_${silenceMs / 1000}S", nowMs)
        }
    }

    /**
     * Compute adaptive sampling cadence based on profile, speed, turns, POI proximity,
     * urban/trail density, battery, thermal pressure, flight, and night-time rest (AP03).
     */
    fun computeSamplingPlan(
        sample: AutopilotSample?,
        context: GeoContextHint = GeoContextHint(),
        turnRateDegPerSec: Double = 0.0
    ): AdaptiveSamplingPlan {
        if (intent == AutopilotIntent.OFF || intent == AutopilotIntent.PAUSED || intent == AutopilotIntent.INCOGNITO) {
            return AdaptiveSamplingPlan(
                intervalMs = 0L,
                minDistanceM = 0f,
                stationaryHeartbeatMs = 0L,
                highAccuracy = false,
                gpsSuspended = true,
                reason = "INTENT_${intent.name}"
            )
        }
        if (state == AutopilotSystemState.IN_FLIGHT || sample?.airplaneMode == true) {
            return AdaptiveSamplingPlan(
                intervalMs = 120_000L,
                minDistanceM = 500f,
                stationaryHeartbeatMs = 120_000L,
                highAccuracy = false,
                gpsSuspended = true,
                reason = "IN_FLIGHT_GPS_SUPPRESSED"
            )
        }
        val lowBattery = (sample?.batteryPercent ?: 100) <= 20
        val thermal = sample?.thermalElevated == true
        val speed = sample?.speedMps ?: 0.0

        var interval = if (state == AutopilotSystemState.ACTIVE || state == AutopilotSystemState.MOVING) {
            profile.movingIntervalMs
        } else {
            profile.baseIntervalMs
        }
        var distance = profile.minDistanceM
        var heartbeat = profile.stationaryHeartbeatMs
        var highAcc = profile == AutopilotProfile.PRECISION
        val reasons = mutableListOf(profile.name)

        when {
            speed >= 25.0 -> {
                interval = (interval * 0.8).toLong().coerceAtLeast(3_000L)
                reasons += "HIGH_SPEED"
            }
            speed < MOVING_SPEED_THRESHOLD_MPS && state == AutopilotSystemState.STATIONARY -> {
                interval = maxOf(interval, 30_000L)
                reasons += "STATIONARY"
            }
        }
        if (turnRateDegPerSec >= 10.0) {
            interval = minOf(interval, 2_500L)
            distance = minOf(distance, 5f)
            highAcc = true
            reasons += "SHARP_TURNS"
        }
        if (context.nearPoiDistanceM != null && context.nearPoiDistanceM <= 250.0) {
            interval = minOf(interval, 5_000L)
            heartbeat = minOf(heartbeat, 25_000L)
            highAcc = true
            reasons += "NEAR_POI"
        }
        if (context.urbanDensityHigh || context.onTrailOrViaFerrata) {
            highAcc = true
            reasons += if (context.onTrailOrViaFerrata) "TRAIL" else "URBAN"
        }
        if (context.isLocalNight && state == AutopilotSystemState.STATIONARY) {
            interval = maxOf(interval, 120_000L)
            heartbeat = maxOf(heartbeat, 120_000L)
            highAcc = false
            reasons += "NIGHT_STATIONARY"
        }
        if (lowBattery || thermal) {
            interval = (interval * 2L).coerceAtLeast(15_000L)
            distance = maxOf(distance, 15f)
            heartbeat = maxOf(heartbeat, 60_000L)
            highAcc = false
            if (lowBattery) reasons += "LOW_BATTERY"
            if (thermal) reasons += "THERMAL_THROTTLE"
        }
        return AdaptiveSamplingPlan(
            intervalMs = interval,
            minDistanceM = distance,
            stationaryHeartbeatMs = heartbeat,
            highAccuracy = highAcc,
            gpsSuspended = false,
            reason = reasons.joinToString("+")
        )
    }

    fun isShowingSimultaneousActiveAndResume(): Boolean {
        val active = intent == AutopilotIntent.RECORDING &&
            state !in setOf(AutopilotSystemState.PAUSED, AutopilotSystemState.PERMISSION_REVOKED, AutopilotSystemState.SIGNAL_LOST)
        val resumeVisible = intent == AutopilotIntent.PAUSED ||
            state in setOf(AutopilotSystemState.PAUSED, AutopilotSystemState.PERMISSION_REVOKED)
        return active && resumeVisible
    }

    fun diagnostics(nowMs: Long = lastGoodFixAtMs ?: 0L): AutopilotDiagnostics = AutopilotDiagnostics(
        sessionId = sessionId,
        intent = intent,
        systemState = state,
        profile = profile,
        lastGoodFixAtMs = lastGoodFixAtMs,
        lastAccuracyMeters = lastAccuracyMeters,
        durablePointCount = durablePointCount,
        pendingSyncCount = pendingSyncCount,
        lastProblem = lastProblem,
        correctiveAction = correctiveAction,
        samplePlan = computeSamplingPlan(lastSample),
        recentTransitions = recentTransitions()
    )

    private fun transitionTo(next: AutopilotSystemState, reason: String, atMs: Long) {
        if (state == next) return
        val prev = state
        state = next
        recordTransition(prev, next, reason, atMs)
    }

    private fun recordTransition(from: AutopilotSystemState, to: AutopilotSystemState, reason: String, atMs: Long) {
        transitions.addLast(AutopilotTransition(from, to, reason, atMs))
        while (transitions.size > maxHistory) transitions.removeFirst()
    }

    companion object {
        const val MOVING_SPEED_THRESHOLD_MPS = 0.8
        const val ACTIVE_HYSTERESIS_SAMPLES = 2
        const val STATIONARY_HYSTERESIS_SAMPLES = 2
        const val STATIONARY_HYSTERESIS_MS = 60_000L
        const val SIGNAL_LOST_TIMEOUT_MS = 180_000L
        private const val MAX_SEEN_IDS = 4_096
    }
}
