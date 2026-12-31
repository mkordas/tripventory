package io.tripventory.android

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal object AndroidLocationBus {
    val samples = MutableSharedFlow<DeviceLocationSample>(extraBufferCapacity = 256)
    val errors = MutableSharedFlow<DeviceLocationError>(extraBufferCapacity = 16)
}

class AndroidGpsLocationRecorder(private val activity: Activity) : DeviceLocationRecorder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sampleJob: Job? = null
    private var errorJob: Job? = null

    private var pendingStart: ((Boolean) -> Unit)? = null

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        if (sampleJob?.isActive == true || pendingStart != null) return
        if (hasPreciseLocation()) {
            startRecording(languageTag, onSample, onError)
            return
        }
        pendingStart = { granted ->
            if (granted) startRecording(languageTag, onSample, onError)
            else onError(DeviceLocationError.PRECISE_LOCATION_REQUIRED)
        }
        activity.requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQUEST_LOCATION_PERMISSION
        )
    }

    private fun hasPreciseLocation() =
        activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    internal fun onPermissionsResult(requestCode: Int) {
        if (requestCode != REQUEST_LOCATION_PERMISSION) return
        val resume = pendingStart ?: return
        pendingStart = null
        resume(hasPreciseLocation())
    }

    private fun startRecording(
        languageTag: String,
        onSample: (DeviceLocationSample) -> Unit,
        onError: (DeviceLocationError) -> Unit,
    ) {
        sampleJob = scope.launch { AndroidLocationBus.samples.collect(onSample) }
        errorJob = scope.launch { AndroidLocationBus.errors.collect(onError) }
        val intent = Intent(activity, RoadTripLocationService::class.java).putExtra(RoadTripLocationService.EXTRA_LANGUAGE_TAG, languageTag)
        try {
            val service = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(intent)
            else activity.startService(intent)
            checkNotNull(service)
        } catch (error: SecurityException) {
            stop()
            onError(DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED)
            return
        } catch (error: Exception) {
            stop()
            onError(DeviceLocationError.PLATFORM_ERROR)
            return
        }
        requestBackgroundExecution()
    }

    // Start the foreground service while visible. The optional exemption is app-wide and survives recording stop.
    private fun requestBackgroundExecution() {
        val power = activity.getSystemService(PowerManager::class.java) ?: return
        if (power.isIgnoringBatteryOptimizations(activity.packageName)) return
        val request = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.fromParts("package", activity.packageName, null),
        )
        try {
            activity.startActivity(request)
        } catch (_: ActivityNotFoundException) {
            // Some devices provide no direct exemption dialog. Keep recording.
        } catch (_: SecurityException) {
            // Device policy may disallow the exemption.
        }
    }

    override fun stop() {
        pendingStart = null
        sampleJob?.cancel(); sampleJob = null
        errorJob?.cancel(); errorJob = null
        activity.stopService(Intent(activity, RoadTripLocationService::class.java))
    }

    companion object {
        private const val REQUEST_LOCATION_PERMISSION = 6417
    }
}
