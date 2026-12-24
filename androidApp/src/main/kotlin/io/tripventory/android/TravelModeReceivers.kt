package io.tripventory.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.TravelModeWakeups
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Delivers this app's own pending intents (it is not exported); [TravelModeWakeups] decides what they may do. */
class TravelModeEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AndroidTravelMode.install(context)
        runBounded { handle(intent) }
    }

    private suspend fun handle(intent: Intent) {
        // Signed out: whatever still wakes up is a leftover.
        val engine = AutoVisitRuntime.headless() ?: return AndroidTravelMode.disarm()
        // Switching off must always work, including recovery when no wake token was attached.
        // When a token is present, verify it so a delayed tap after an account switch cannot stop the new account.
        if (intent.action == ACTION_TURN_OFF) {
            val token = AndroidTravelMode.wakeTokenOf(intent)?.takeIf { it.isNotBlank() }
            if (token == null || AndroidTravelMode.acceptsWake(engine, token)) {
                runCatching { engine.stopTravelMode() }
            } else if (AndroidTravelMode.isLeftover(token)) {
                AndroidTravelMode.replan()
            }
            return
        }
        val token = AndroidTravelMode.wakeTokenOf(intent) ?: return
        if (!AndroidTravelMode.acceptsWake(engine, token)) {
            if (AndroidTravelMode.isLeftover(token)) AndroidTravelMode.replan() // Matches the platform to the stored consent.
            return
        }
        val wakeups = TravelModeWakeups(engine, AndroidTravelMode.wakeup(engine, token))
        when (intent.action) {
            ACTION_REGION -> wakeups.onRegion(
                entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false),
                rearm = intent.getIntExtra(AndroidTravelMode.EXTRA_SLOT, -1) >= AndroidTravelMode.REARM_SLOT,
            )
            ACTION_RETRY -> wakeups.onRetry(intent.getLongExtra(AndroidTravelMode.EXTRA_BURST_ENDS_AT, 0L))
            ACTION_EXPIRED -> engine.resumeOrRetryLater()
            ACTION_REMINDER -> wakeups.onReminder()
            ACTION_STATUS_DISMISSED -> wakeups.onStatusDismissed()
        }
    }

    companion object {
        const val ACTION_REGION = "io.tripventory.action.TRAVEL_REGION"
        const val ACTION_RETRY = "io.tripventory.action.TRAVEL_RETRY"
        const val ACTION_EXPIRED = "io.tripventory.action.TRAVEL_EXPIRED"
        const val ACTION_REMINDER = "io.tripventory.action.TRAVEL_REMINDER"
        const val ACTION_TURN_OFF = "io.tripventory.action.TRAVEL_TURN_OFF"
        const val ACTION_STATUS_DISMISSED = "io.tripventory.action.TRAVEL_STATUS_DISMISSED"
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
