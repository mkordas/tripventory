package io.tripventory.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.AutoVisitEngine
import io.tripventory.compose.autovisit.TravelModeStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Region hints, expiry, reminder and "Turn off". Not exported: only this app's own pending intents reach it. */
class TravelModeEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AndroidTravelMode.install(context)
        runBounded { handle(intent) }
    }

    private suspend fun handle(intent: Intent) {
        // Signed out: whatever still wakes up is a leftover.
        val engine = AutoVisitRuntime.headless() ?: return AndroidTravelMode.disarm()
        val token = AndroidTravelMode.wakeTokenOf(intent) ?: return
        if (!AndroidTravelMode.acceptsWake(engine, token)) return
        when (intent.action) {
            ACTION_REGION -> {
                val entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)
                val rearm = intent.getIntExtra(AndroidTravelMode.EXTRA_SLOT, -1) == AndroidTravelMode.REARM_SLOT
                if (rearm && !entering) AndroidTravelMode.replan()
                if (rearm || !entering || AndroidTravelMode.blockedStatus() != null) return
                val endsAt = engine.tryStartBurst() ?: return
                if (AndroidTravelMode.acceptsWake(engine, token) && AndroidTravelMode.startBurst(endsAt, token)) return
                // Shown as paused until the retry succeeds, because its location may never arrive.
                if (!AndroidTravelMode.acceptsWake(engine, token)) return
                val waiting = AndroidTravelMode.requestStartRetry(endsAt, token)
                startDenied(engine, token)
                if (waiting && AndroidTravelMode.acceptsWake(engine, token)) engine.holdBurstForRetry()
            }
            ACTION_RETRY -> {
                val endsAt = intent.getLongExtra(AndroidTravelMode.EXTRA_BURST_ENDS_AT, 0L)
                if (AndroidTravelMode.blockedStatus() != null) return engine.endBurst()
                val consent = engine.snapshot.value.consent?.takeIf { it.travelModeActive(System.currentTimeMillis()) } ?: return
                if (endsAt <= System.currentTimeMillis()) return
                if (AndroidTravelMode.acceptsWake(engine, token) && AndroidTravelMode.startBurst(endsAt, token)) {
                    engine.holdBurst(endsAt)
                    AndroidTravelMode.report(engine, consent, TravelModeStatus.ACTIVE)
                } else startDenied(engine, token)
            }
            ACTION_EXPIRED -> engine.resume()
            ACTION_TURN_OFF -> engine.stopTravelMode()
            ACTION_REMINDER -> {
                AndroidTravelMode.replan()
                if (!AndroidTravelMode.acceptsWake(engine, token)) return
                val snapshot = engine.snapshot.value
                val consent = snapshot.consent?.takeIf { it.untilOff && it.travelModeActive(System.currentTimeMillis()) } ?: return
                AndroidTravelMode.showStatus(consent, snapshot.travelMode, reminder = true)
            }
        }
    }

    private suspend fun startDenied(engine: AutoVisitEngine, token: String) {
        if (!AndroidTravelMode.acceptsWake(engine, token)) return
        engine.endBurst()
        val consent = engine.snapshot.value.consent ?: return
        AndroidTravelMode.report(engine, consent, TravelModeStatus.BACKGROUND_START_DENIED)
    }

    companion object {
        const val ACTION_REGION = "io.tripventory.action.TRAVEL_REGION"
        const val ACTION_RETRY = "io.tripventory.action.TRAVEL_RETRY"
        const val ACTION_EXPIRED = "io.tripventory.action.TRAVEL_EXPIRED"
        const val ACTION_REMINDER = "io.tripventory.action.TRAVEL_REMINDER"
        const val ACTION_TURN_OFF = "io.tripventory.action.TRAVEL_TURN_OFF"
    }
}

/**
 * Proximity alerts do not survive a restart or an update. They are registered again only when consent is still
 * valid and every permission is still granted; otherwise the status notification asks to open the app. After a
 * force-stop Android sends nothing, so monitoring returns when the app is opened.
 */
class TravelModeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        AndroidTravelMode.install(context)
        runBounded { AndroidTravelMode.replan() }
    }
}

/** Keeps the process alive for the work, within the time Android gives a background receiver. */
private fun BroadcastReceiver.runBounded(work: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.Main.immediate).launch {
        try {
            withTimeoutOrNull(9_000L) { work() }
        } finally {
            pending.finish()
        }
    }
}
