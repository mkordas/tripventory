package io.tripventory.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        val fineGranted = activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) {
            activity.requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_LOCATION_PERMISSION
            )
            onError(DeviceLocationError.PRECISE_LOCATION_REQUIRED)
            return
        }
        if (sampleJob?.isActive == true) return

        sampleJob = scope.launch { AndroidLocationBus.samples.collect(onSample) }
        errorJob = scope.launch { AndroidLocationBus.errors.collect(onError) }
        val intent = Intent(activity, RoadTripLocationService::class.java).putExtra(RoadTripLocationService.EXTRA_LANGUAGE_TAG, languageTag)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(intent)
            else activity.startService(intent)
        } catch (error: SecurityException) {
            stop()
            onError(DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED)
        } catch (error: Exception) {
            stop()
            onError(DeviceLocationError.PLATFORM_ERROR)
        }
    }

    override fun stop() {
        sampleJob?.cancel(); sampleJob = null
        errorJob?.cancel(); errorJob = null
        activity.stopService(Intent(activity, RoadTripLocationService::class.java))
    }

    companion object {
        private const val REQUEST_LOCATION_PERMISSION = 6417
    }
}
