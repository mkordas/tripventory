package io.tripventory.android

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import io.tripventory.compose.autovisit.AutoVisitRuntime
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AndroidTravelMode.install(this)
        lastStartId = startId
        running = this
        try {
            val notification = AndroidTravelMode.burstNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(AndroidTravelMode.BURST_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else startForeground(AndroidTravelMode.BURST_NOTIFICATION_ID, notification)
        } catch (_: IllegalStateException) {
            finish()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            finish()
            return START_NOT_STICKY
        }
        if (burst != null) return START_NOT_STICKY // A second region hint never extends a running burst.
        val now = System.currentTimeMillis()
        val endsAt = (intent?.getLongExtra(AndroidTravelMode.EXTRA_BURST_ENDS_AT, 0L) ?: 0L)
            .coerceAtMost(now + TravelModePolicy.BURST_MAX_MS)
        val next = AutoVisitUpdates(this, precise = true, ::onLocation)
        if (endsAt <= now || !consentActive(now) || !next.start()) {
            finish()
            return START_NOT_STICKY
        }
        updates = next
        lastUsefulAtMs = now
        burst = scope.launch {
            withTimeoutOrNull(endsAt - now) { watchConsent() }
            finish()
        }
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
        AutoVisitRuntime.headless()?.closeBurst()
        stopSelf(lastStartId)
        ended?.cancel()
    }

    private fun consentActive(now: Long): Boolean =
        AutoVisitRuntime.headless()?.snapshot?.value?.consent?.travelModeActive(now) == true

    private suspend fun watchConsent() {
        while (true) {
            val now = System.currentTimeMillis()
            if (!consentActive(now) || now - lastUsefulAtMs > TravelModePolicy.BURST_IDLE_MS) break
            delay(5_000L)
        }
    }

    private fun onLocation(location: Location) {
        scope.launch {
            val outcome = AutoVisitRuntime.headless()?.process(location.toAutoVisitSample(), AutoVisitTrigger.GEOFENCE) ?: return@launch
            if (outcome.remaining > 0) lastUsefulAtMs = System.currentTimeMillis()
            if (outcome.sealed + outcome.suggested > 0) {
                // A finished place must not wake the phone again on every return.
                val own = burst
                AndroidTravelMode.replan()
                if (outcome.remaining == 0 && burst === own) finish() // Not a newer burst in the same service.
            }
        }
    }

    override fun onDestroy() {
        updates?.stop()
        updates = null
        // After finish() the reservation may already belong to the next burst.
        if (burst != null) AutoVisitRuntime.headless()?.closeBurst()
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
