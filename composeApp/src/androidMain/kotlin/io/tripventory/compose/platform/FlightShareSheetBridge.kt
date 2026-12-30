package io.tripventory.compose.platform

import android.app.Activity
import android.content.Intent
import java.lang.ref.WeakReference

/** Installed by MainActivity so dedicated Fly Together bridges can use the active foreground Activity. */
object AndroidFlightShareHost {
    private var activityRef: WeakReference<Activity>? = null
    private var previousBrightness: Float? = null

    fun install(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun currentActivity(): Activity? = activityRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    fun setBrightnessBoost(enabled: Boolean) {
        val activity = currentActivity() ?: return
        activity.runOnUiThread {
            val lp = activity.window.attributes
            if (enabled) {
                if (previousBrightness == null) previousBrightness = lp.screenBrightness
                lp.screenBrightness = 0.92f
            } else {
                previousBrightness?.let { lp.screenBrightness = it }
                previousBrightness = null
            }
            activity.window.attributes = lp
        }
    }

    fun onActivityStop() {
        setBrightnessBoost(false)
        stopFlightNearbyAdvertising()
        stopFlightNearbyScanning()
        FlightNearbyLifecycleBridge.onBackgrounded()
    }
}

actual fun shareFlightTextAndUrl(title: String, text: String, url: String?): Boolean {
    val activity = AndroidFlightShareHost.currentActivity() ?: return false
    val combined = if (url.isNullOrBlank()) text else "$text\n$url"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, combined)
    }
    return runCatching {
        activity.startActivity(Intent.createChooser(intent, title))
        true
    }.getOrDefault(false)
}
