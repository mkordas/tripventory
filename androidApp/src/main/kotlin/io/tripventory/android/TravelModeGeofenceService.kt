package io.tripventory.android

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.AutoVisitEngine
import io.tripventory.compose.autovisit.AutoVisitTrigger
import io.tripventory.compose.autovisit.TravelModePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One verification burst: precise fixes for at most eight minutes, with a visible notification. It ends earlier
 * after a detection, when no eligible place is near, or as soon as Travel Mode ends. It never restarts itself.
 */
class TravelModeGeofenceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updates: AutoVisitUpdates? = null
    private var lastUsefulAtMs = 0L
    private var burst: Job? = null
    private var lastStartId = 0
    private var boundEngine: AutoVisitEngine? = null
    private var boundToken: String? = null
    private var boundBurstId: Any? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AndroidTravelMode.install(this)
        lastStartId = startId
        running = this
        if (burst == null) { // Before the first possible failure, so that finish() can release the reservation.
            boundEngine = AutoVisitRuntime.headless()
            boundToken = AndroidTravelMode.wakeTokenOf(intent)
        }
        try {
            val notification = AndroidTravelMode.burstNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(AndroidTravelMode.BURST_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else startForeground(AndroidTravelMode.BURST_NOTIFICATION_ID, notification)
        } catch (_: IllegalStateException) {
            return refused()
        } catch (_: SecurityException) {
            return refused()
        }
        if (burst != null) return START_NOT_STICKY // A second region hint never extends a running burst.
        val now = System.currentTimeMillis()
        val endsAt = (intent?.getLongExtra(AndroidTravelMode.EXTRA_BURST_ENDS_AT, 0L) ?: 0L)
            .coerceAtMost(now + TravelModePolicy.BURST_MAX_MS)
        val captured = boundEngine
        val token = boundToken
        val burstId = Any()
        boundBurstId = burstId
        if (captured == null || token == null) { finish(); return START_NOT_STICKY }
        val next = AutoVisitUpdates(this, precise = true) { location -> onLocation(location, captured, token, burstId) }
        if (endsAt <= now || !consentActive(now) || !next.start()) {
            finishAndReportPermissionLoss()
            return START_NOT_STICKY
        }
        updates = next
        lastUsefulAtMs = now
        burst = scope.launch {
            withTimeoutOrNull(endsAt - now) { watchConsent() }
            finishAndReportPermissionLoss()
        }
        return START_NOT_STICKY
    }

    private fun refused(): Int {
        val engine = boundEngine
        val token = boundToken
        finish()
        if (engine != null && token != null) AndroidTravelMode.burstRefused(engine, token)
        return START_NOT_STICKY
    }

    /**
     * Ends the burst. Stopping by the last seen start ID keeps the service alive when Android has already queued
     * another start, which must still reach startForeground().
     */
    fun finish() {
        updates?.stop()
        updates = null
        val ended = burst
        burst = null
        boundEngine?.takeIf { AndroidTravelMode.acceptsWake(it, boundToken) }?.closeBurst()
        boundEngine = null
        boundToken = null
        boundBurstId = null
        stopSelf(lastStartId)
        ended?.cancel()
    }

    /** Re-evaluate the visible paused state after stopping a burst on a lost permission.
     * A stale callback from another account/consent may not re-arm anything. */
    private fun finishAndReportPermissionLoss() {
        val wanted = boundEngine?.takeIf { AndroidTravelMode.acceptsWake(it, boundToken) }
            ?.snapshot?.value?.consent?.takeIf {
                it.travelModeActive(System.currentTimeMillis()) && AndroidTravelMode.blockedStatus() != null
            }
        finish()
        // The serialized platform apply rechecks the exact current consent, removes alerts
        // while blocked, and reports the appropriate permission status.
        if (wanted != null) AndroidTravelMode.apply(wanted)
    }

    private fun consentActive(now: Long): Boolean =
        boundEngine?.let { AndroidTravelMode.acceptsWake(it, boundToken) &&
            it.snapshot.value.consent?.travelModeActive(now) == true && AndroidTravelMode.blockedStatus() == null } == true

    private suspend fun watchConsent() {
        while (true) {
            val now = System.currentTimeMillis()
            if (!consentActive(now) || now - lastUsefulAtMs > TravelModePolicy.BURST_IDLE_MS) break
            delay(5_000L)
        }
    }

    private fun onLocation(location: Location, captured: AutoVisitEngine, token: String, burstId: Any) {
        fun sameBurst() = boundEngine === captured && boundToken == token && boundBurstId === burstId
        scope.launch {
            if (!sameBurst()) return@launch
            if (!consentActive(System.currentTimeMillis())) { finishAndReportPermissionLoss(); return@launch }
            val outcome = captured.process(location.toAutoVisitSample(), AutoVisitTrigger.GEOFENCE) {
                sameBurst() && consentActive(System.currentTimeMillis())
            }
            if (!sameBurst()) return@launch
            if (!consentActive(System.currentTimeMillis())) { finishAndReportPermissionLoss(); return@launch }
            if (outcome.remaining > 0) lastUsefulAtMs = System.currentTimeMillis()
            if (outcome.sealed + outcome.suggested > 0) {
                // A finished place must not wake the phone again on every return.
                AndroidTravelMode.startReplan().join()
                if (outcome.remaining == 0 && sameBurst()) finish()
            }
        }
    }

    override fun onDestroy() {
        updates?.stop()
        updates = null
        // After finish() the reservation may already belong to the next burst.
        if (burst != null) boundEngine?.takeIf { AndroidTravelMode.acceptsWake(it, boundToken) }?.closeBurst()
        scope.cancel()
        if (running === this) running = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private var running: TravelModeGeofenceService? = null

        /** Turned off or signed out: ends a running burst at once, without racing a start that is still queued. */
        fun finishRunning() {
            running?.finish()
        }
    }
}
