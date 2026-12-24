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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One verification burst: precise fixes for at most eight minutes, with a visible notification. It ends earlier
 * after a detection, when no eligible place is near, or as soon as Travel Mode ends. It never restarts itself.
 */
class TravelModeGeofenceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updates: AutoVisitUpdates? = null
    private var lastUsefulAtMs = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AndroidTravelMode.install(this)
        try {
            val notification = AndroidTravelMode.burstNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(AndroidTravelMode.BURST_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else startForeground(AndroidTravelMode.BURST_NOTIFICATION_ID, notification)
        } catch (_: IllegalStateException) {
            stopSelf()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (updates != null) return START_NOT_STICKY // A second region hint never extends a running burst.
        val now = System.currentTimeMillis()
        val endsAt = (intent?.getLongExtra(AndroidTravelMode.EXTRA_BURST_ENDS_AT, 0L) ?: 0L)
            .coerceAtMost(now + TravelModePolicy.BURST_MAX_MS)
        val next = AutoVisitUpdates(this, precise = true, ::onLocation)
        if (endsAt <= now || AutoVisitRuntime.headless() == null || !next.start()) {
            stopSelf()
            return START_NOT_STICKY
        }
        updates = next
        lastUsefulAtMs = now
        scope.launch {
            delay(endsAt - now)
            stopSelf()
        }
        scope.launch { watchConsent() }
        return START_NOT_STICKY
    }

    private suspend fun watchConsent() {
        while (true) {
            val now = System.currentTimeMillis()
            val active = AutoVisitRuntime.headless()?.snapshot?.value?.consent?.travelModeActive(now) == true
            if (!active || now - lastUsefulAtMs > TravelModePolicy.BURST_IDLE_MS) break
            delay(5_000L)
        }
        stopSelf()
    }

    private fun onLocation(location: Location) {
        scope.launch {
            val outcome = AutoVisitRuntime.headless()?.process(location.toAutoVisitSample(), AutoVisitTrigger.GEOFENCE) ?: return@launch
            if (outcome.remaining > 0) lastUsefulAtMs = System.currentTimeMillis()
            else if (outcome.sealed + outcome.suggested > 0) stopSelf()
        }
    }

    override fun onDestroy() {
        updates?.stop()
        updates = null
        AutoVisitRuntime.headless()?.closeSession(AutoVisitTrigger.GEOFENCE)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
