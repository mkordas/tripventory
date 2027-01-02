package io.tripventory.android

import android.Manifest
import android.app.Activity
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Native callbacks must belong to the exact explicit recording request, not just the current collector. */
internal class AndroidLocationSessionGate {
    private val current = AtomicReference<String?>(null)
    fun begin(): String = UUID.randomUUID().toString().also { current.set(it) }
    fun isCurrent(id: String): Boolean = current.get() == id
    fun hasCurrent(): Boolean = current.get() != null
    fun end(id: String): Boolean {
        while (true) {
            val owned = current.get()
            if (owned != id) return false
            if (current.compareAndSet(owned, null)) return true
        }
    }
    fun accepts(receiver: String, emitted: String): Boolean = receiver == emitted && isCurrent(receiver)
}

internal data class AndroidLocationEvent<T>(val sessionId: String, val value: T)

internal object AndroidLocationBus {
    val sessions = AndroidLocationSessionGate()
    val samples = MutableSharedFlow<AndroidLocationEvent<DeviceLocationSample>>(extraBufferCapacity = 256)
    val errors = MutableSharedFlow<AndroidLocationEvent<DeviceLocationError>>(extraBufferCapacity = 16)
}

class AndroidGpsLocationRecorder(private val activity: Activity) : DeviceLocationRecorder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sampleJob: Job? = null
    private var errorJob: Job? = null
    private var sessionId: String? = null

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
        if (sampleJob?.isActive == true && sessionId?.let(AndroidLocationBus.sessions::isCurrent) == true) return
        sampleJob?.cancel()
        errorJob?.cancel()
        val id = AndroidLocationBus.sessions.begin()
        sessionId = id
        sampleJob = scope.launch {
            AndroidLocationBus.samples.collect { event ->
                if (AndroidLocationBus.sessions.accepts(id, event.sessionId)) onSample(event.value)
            }
        }
        errorJob = scope.launch {
            AndroidLocationBus.errors.collect { event ->
                if (AndroidLocationBus.sessions.accepts(id, event.sessionId)) onError(event.value)
            }
        }
        val intent = Intent(activity, RoadTripLocationService::class.java)
            .putExtra(RoadTripLocationService.EXTRA_LANGUAGE_TAG, languageTag)
            .putExtra(RoadTripLocationService.EXTRA_RECORDING_SESSION, id)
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
        val id = sessionId
        sessionId = null
        // Disposing an obsolete Activity must not stop a newer Activity's recording.
        if (id != null && AndroidLocationBus.sessions.end(id)) {
            activity.stopService(Intent(activity, RoadTripLocationService::class.java))
        }
    }

    companion object {
        private const val REQUEST_LOCATION_PERMISSION = 6417
    }
}
