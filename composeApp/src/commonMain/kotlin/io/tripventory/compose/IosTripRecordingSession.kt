package io.tripventory.compose

/** Core Location sends its initial authorization asynchronously, even when no trip is being recorded. */
internal enum class IosTripAuthorization { ALWAYS, WHEN_IN_USE, NOT_DETERMINED, DENIED, RESTRICTED }

/**
 * Explicit trip recording is the only owner of the background location request.
 * Keeping that lifetime separate from authorization prevents a late or initial
 * delegate callback from arming GPS after launch, denial, stop or disposal.
 */
internal class IosTripRecordingSession(
    private val requestAlways: () -> Unit,
    private val startUpdates: () -> Unit,
    private val stopUpdates: () -> Unit,
) {
    private var onSample: ((DeviceLocationSample) -> Unit)? = null
    private var onError: ((DeviceLocationError) -> Unit)? = null
    private var requestedAlways = false
    var isCollecting = false
        private set

    fun begin(sample: (DeviceLocationSample) -> Unit, error: (DeviceLocationError) -> Unit) {
        if (onSample != null) stop()
        onSample = sample
        onError = error
    }

    fun authorizationChanged(status: IosTripAuthorization) {
        if (onSample == null) return
        when {
            status == IosTripAuthorization.ALWAYS -> {
                if (!isCollecting) {
                    isCollecting = true
                    startUpdates()
                }
            }
            status == IosTripAuthorization.DENIED -> failAuthorization(DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED)
            isCollecting || status == IosTripAuthorization.RESTRICTED ->
                failAuthorization(DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED)
            // Core Location manages the two-step Always prompt. Never request it
            // again from its own callback; another explicit recording can retry.
            !requestedAlways -> {
                requestedAlways = true
                requestAlways()
            }
        }
    }

    fun deliver(sample: DeviceLocationSample) {
        if (isCollecting) onSample?.invoke(sample)
    }

    fun reportError(error: DeviceLocationError) {
        onError?.invoke(error)
    }

    fun stop() {
        // Invalidate before invoking the platform: a late/reentrant authorization
        // or sample callback must not re-arm recording or emit a sample.
        onSample = null
        onError = null
        requestedAlways = false
        isCollecting = false
        stopUpdates()
    }

    private fun failAuthorization(error: DeviceLocationError) {
        val callback = onError
        stop()
        callback?.invoke(error)
    }
}
