package io.tripventory.compose.autovisit

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Clock
import kotlin.time.Instant

/** One raw device sample. It lives in memory only: never stored, logged or sent. */
class AutoVisitSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Double,
    val speedMps: Double?,
    val sampleEpochMs: Long,
    val receivedEpochMs: Long,
    val isMock: Boolean,
) {
    // A coordinate must not reach a log or crash report through string interpolation.
    override fun toString(): String = "AutoVisitSample(redacted)"
}

/** Live fixes while the app is in front (about every ten seconds). It never asks for a permission by itself. */
interface LocationSource {
    fun start(onSample: (AutoVisitSample, stillAllowed: () -> Boolean) -> Unit)
    fun stop()
}

class TravelModeRegion(val latitude: Double, val longitude: Double, val radiusM: Double)

/** Regions to watch around the current position. [rearm] is watched for leaving; the rest only for arriving. */
class TravelModePlan(val regions: List<TravelModeRegion>, val rearm: TravelModeRegion?)

/** Platform region monitoring for Travel Mode. Implementations hold no consent of their own. */
interface TravelModePlatform {
    /** Asks for the permissions Travel Mode needs; called only from the user's action of switching it on. */
    fun requestPermissions()

    /** Re-plans monitoring for [consent], or removes every region, alarm and notification when it is null. */
    fun apply(consent: AutoVisitConsent?)
}

/**
 * Also offers the samples of an explicitly started road trip to the detector. The recording itself, its
 * upload and its errors are untouched.
 */
class AutoVisitTripRecorder(
    private val delegate: DeviceLocationRecorder,
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val onStopped: () -> Unit = {},
    private val onSample: (AutoVisitSample, stillAllowed: () -> Boolean) -> Unit,
) : DeviceLocationRecorder {
    private var registration: MutableStateFlow<Boolean>? = null

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        registration?.let { it.value = false; onStopped() }
        val gate = MutableStateFlow(true)
        registration = gate
        delegate.start(languageTag, { sample ->
            onSample(sample)
            if (gate.value) sample.toAutoVisitSample(clockMs())?.let { this.onSample(it) { gate.value } }
        }, onError)
    }

    override fun stop() {
        registration?.value = false
        registration = null
        onStopped()
        delegate.stop()
    }
}

internal fun DeviceLocationSample.toAutoVisitSample(nowMs: Long): AutoVisitSample? {
    // Prefer the monotonic age: satellite time and the device clock may disagree by seconds.
    val sampledAt = ageMillis?.let { nowMs - it.coerceAtLeast(0) }
        ?: runCatching { Instant.parse(recordedAt).toEpochMilliseconds() }.getOrNull()
        ?: return null
    return AutoVisitSample(
        latitude, longitude, accuracyMeters, speedMetersPerSecond, sampledAt, nowMs, isMock,
    )
}
