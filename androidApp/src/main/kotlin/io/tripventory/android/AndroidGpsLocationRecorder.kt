package io.tripventory.android

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.ViewTreeObserver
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

    private val pendingStart = PendingGpsPermission()
    private var promptToken: Long? = null
    private var focusListener: Pair<ViewTreeObserver, ViewTreeObserver.OnWindowFocusChangeListener>? = null

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        if (sampleJob?.isActive == true || pendingStart.isPending) return
        clearPrompt()
        val token = prompts.begin()
        promptToken = token
        if (hasPreciseLocation()) {
            startRecording(token, languageTag, onSample, onError)
            return
        }
        val requestCode = pendingStart.begin { granted ->
            if (!prompts.isCurrent(token)) return@begin
            if (activity.isFinishing || activity.isDestroyed) {
                clearPrompt()
                return@begin
            }
            if (granted) {
                startRecording(token, languageTag, onSample, onError)
            } else {
                clearPrompt()
                onError(DeviceLocationError.PRECISE_LOCATION_REQUIRED)
            }
        }
        if (requestCode == null) {
            clearPrompt()
            onError(DeviceLocationError.PLATFORM_ERROR)
            return
        }
        try {
            activity.requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                requestCode
            )
        } catch (_: Exception) {
            pendingStart.cancel()
            clearPrompt()
            onError(DeviceLocationError.PLATFORM_ERROR)
        }
    }

    private fun hasPreciseLocation() =
        activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    internal fun onPermissionsResult(requestCode: Int) {
        pendingStart.complete(requestCode, hasPreciseLocation())
    }

    private fun startRecording(
        token: Long,
        languageTag: String,
        onSample: (DeviceLocationSample) -> Unit,
        onError: (DeviceLocationError) -> Unit,
    ) {
        if (!prompts.isCurrent(token) || activity.isFinishing || activity.isDestroyed) {
            clearPrompt()
            return
        }
        sampleJob = scope.launch {
            AndroidLocationBus.samples.collect { sample ->
                onSample(sample)
                // Never offer the persistent exemption on mere service intent acceptance.
                // Before the session-tagged service registration contract (#1239) lands,
                // a fresh actual sample is the narrow available readiness witness.
                if (prompts.claimFreshSample(token, SystemClock.elapsedRealtime(), sample.ageMillis)) {
                    requestBackgroundExecutionWhenVisible(token)
                }
            }
        }
        errorJob = scope.launch {
            AndroidLocationBus.errors.collect { error ->
                clearPrompt()
                onError(error)
            }
        }
        val intent = Intent(activity, RoadTripLocationService::class.java).putExtra(RoadTripLocationService.EXTRA_LANGUAGE_TAG, languageTag)
        try {
            val service = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(intent)
            else activity.startService(intent)
            checkNotNull(service)
            prompts.recordingStarted(token, SystemClock.elapsedRealtime())
        } catch (error: SecurityException) {
            stop()
            onError(DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED)
            return
        } catch (error: Exception) {
            stop()
            onError(DeviceLocationError.PLATFORM_ERROR)
            return
        }
    }

    private fun requestBackgroundExecutionWhenVisible(token: Long) {
        if (!prompts.isCurrent(token) || activity.isFinishing || activity.isDestroyed) return
        if (activity.hasWindowFocus()) {
            requestBackgroundExecution()
            return
        }
        val observer = activity.window.decorView.viewTreeObserver
        if (!observer.isAlive) return
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) {
                removeFocusListener()
                if (prompts.isCurrent(token) && !activity.isFinishing && !activity.isDestroyed) {
                    requestBackgroundExecution()
                }
            }
        }
        focusListener = observer to listener
        observer.addOnWindowFocusChangeListener(listener)
    }

    private fun removeFocusListener() {
        focusListener?.let { (observer, listener) ->
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
        }
        focusListener = null
    }

    private fun clearPrompt() {
        promptToken?.let(prompts::stop)
        promptToken = null
        removeFocusListener()
    }

    // This optional exemption is app-wide, persistent, and never starts a recording.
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
        pendingStart.cancel()
        clearPrompt()
        sampleJob?.cancel(); sampleJob = null
        errorJob?.cancel(); errorJob = null
        activity.stopService(Intent(activity, RoadTripLocationService::class.java))
    }

    companion object {
        // Activities share the process. A superseded Activity may not offer an exemption
        // or clear the newer explicit Start's prompt.
        private val prompts = RecordingPromptGate()
    }
}
