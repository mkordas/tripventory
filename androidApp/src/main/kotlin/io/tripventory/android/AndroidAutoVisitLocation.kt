package io.tripventory.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import io.tripventory.compose.autovisit.AutoVisitSample
import io.tripventory.compose.autovisit.LocationSource
import io.tripventory.compose.autovisit.TravelModePolicy
import kotlinx.coroutines.flow.MutableStateFlow

/** Age from the monotonic clock: satellite time and the device clock may differ. */
internal fun Location.ageMillis(): Long =
    ((SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000L).coerceAtLeast(0L)

@Suppress("DEPRECATION")
internal fun Location.isSimulated(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) isMock else isFromMockProvider

internal fun Location.toAutoVisitSample(): AutoVisitSample {
    val now = System.currentTimeMillis()
    return AutoVisitSample(
        latitude = latitude,
        longitude = longitude,
        // A fix without an accuracy is not evidence; infinity is rejected by the detector.
        accuracyM = if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
        speedMps = if (hasSpeed()) speed.toDouble().coerceAtLeast(0.0) else null,
        sampleEpochMs = now - ageMillis(),
        receivedEpochMs = now,
        isMock = isSimulated(),
    )
}

internal fun Context.hasPermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** The framework's fused provider where it exists (Android 12+), GPS otherwise. No Play Services (OD-51). */
internal fun LocationManager.autoVisitProvider(): String? {
    val preferred = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
    }
    return preferred.firstOrNull { it in allProviders && isProviderEnabled(it) }
}

/** Continuous updates with a bounded interval. Returns false when the system offers no usable provider. */
internal class AutoVisitUpdates(context: Context, private val precise: Boolean, private val onLocation: (Location) -> Unit) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var listener: LocationListener? = null

    @SuppressLint("MissingPermission") // Checked first; a revocation in between arrives as SecurityException.
    fun start(): Boolean {
        if (listener != null) return true
        if (!app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) return false
        val provider = manager.autoVisitProvider() ?: return false
        val next = object : LocationListener {
            override fun onLocationChanged(location: Location) = onLocation(location)
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Deprecated by Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val request = LocationRequest.Builder(TravelModePolicy.BURST_INTERVAL_MS)
                    .setQuality(if (precise) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                    .build()
                manager.requestLocationUpdates(provider, request, app.mainExecutor, next)
            } else {
                manager.requestLocationUpdates(provider, TravelModePolicy.BURST_INTERVAL_MS, 0f, next, Looper.getMainLooper())
            }
            listener = next
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun stop() {
        listener?.let { runCatching { manager.removeUpdates(it) } }
        listener = null
    }
}

/**
 * Balanced updates while Explore is open. It runs only between the activity's start and stop, and without precise
 * location permission it simply stays quiet: asking belongs to the consent screen (TV-824).
 */
internal class AndroidForegroundLocationSource(context: Context) : LocationSource {
    private val app = context.applicationContext
    private var onSample: ((AutoVisitSample, () -> Boolean) -> Unit)? = null
    private var registration: MutableStateFlow<Boolean>? = null
    private var updates: AutoVisitUpdates? = null
    private var visible = false

    override fun start(onSample: (AutoVisitSample, () -> Boolean) -> Unit) {
        this.onSample = onSample
        refresh()
    }

    override fun stop() {
        onSample = null
        refresh()
    }

    fun setVisible(visible: Boolean) {
        this.visible = visible
        refresh()
    }

    private fun refresh() {
        registration?.value = false
        registration = null
        updates?.stop()
        updates = null
        val sink = onSample ?: return
        if (!visible) return
        val gate = MutableStateFlow(true)
        registration = gate
        val allowed = { gate.value && app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) }
        updates = AutoVisitUpdates(app, precise = false) { location ->
            if (allowed()) sink(location.toAutoVisitSample(), allowed)
        }.takeIf { it.start() }
        if (updates == null) gate.value = false
    }
}
