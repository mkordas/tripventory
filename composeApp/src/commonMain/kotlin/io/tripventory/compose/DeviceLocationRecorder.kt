package io.tripventory.compose

/** Stable platform error identifiers. Visible copy is provided by the shared localized UI catalogue. */
enum class DeviceLocationError {
    PRECISE_LOCATION_REQUIRED,
    ANDROID_BACKGROUND_RECORDING_DENIED,
    IOS_LOCATION_ALWAYS_DENIED,
    IOS_LOCATION_ALWAYS_REQUIRED,
    GPS_DISABLED,
    LOCATION_PERMISSION_REVOKED,
    GPS_PROVIDER_UNAVAILABLE,
    PLATFORM_ERROR
}

/** A platform adapter backed by the device location service. Recording only starts after a user action. */
interface DeviceLocationRecorder {
    fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit)
    fun stop()
}

data class DeviceLocationSample(
    val clientSampleId: String,
    val recordedAt: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val headingDegrees: Double? = null,
    /** Age when delivered, from the device's monotonic clock where the platform offers one. */
    val ageMillis: Long? = null,
    /** The platform marked this position as simulated; it may still be recorded but is never visit evidence. */
    val isMock: Boolean = false
)
