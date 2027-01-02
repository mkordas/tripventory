package io.tripventory.compose

/** Core Location sends its initial authorization asynchronously, even when no trip is being recorded. */
internal enum class IosTripAuthorization { ALWAYS, WHEN_IN_USE, NOT_DETERMINED, DENIED, RESTRICTED }

/**
 * Explicit trip recording is the only owner of the background location request.
 * Keeping that lifetime separate from authorization prevents a late or initial
 * delegate callback from arming GPS after launch, denial, stop or disposal.
 */
internal class IosTripRecordingSession(
    private val requestWhenInUse: () -> Unit,
    private val startUpdates: () -> Unit,
    private val stopUpdates: () -> Unit,
) {
    private var onSample: ((DeviceLocationSample) -> Unit)? = null
    private var onError: ((DeviceLocationError) -> Unit)? = null
    private var requestedWhenInUse = false
    var isCollecting = false
        private set

    fun begin(sample: (DeviceLocationSample) -> Unit, error: (DeviceLocationError) -> Unit): Boolean {
        // A duplicate explicit Start must not replace the live callbacks or
        // reset the current recording. Stop is the only way to retire them.
        if (onSample != null) return false
        onSample = sample
        onError = error
        return true
    }

    fun authorizationChanged(status: IosTripAuthorization) {
        if (onSample == null) return
        when {
            status == IosTripAuthorization.ALWAYS || status == IosTripAuthorization.WHEN_IN_USE -> {
                if (!isCollecting) {
                    isCollecting = true
                    startUpdates()
                }
            }
            status == IosTripAuthorization.DENIED -> failAuthorization(DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED)
            isCollecting || status == IosTripAuthorization.RESTRICTED ->
                failAuthorization(DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED)
            // Explicit foreground started trip uses When In Use with the
            // background indicator. No Always request is necessary for it.
            // Never duplicate the prompt from a passive authorization callback.
            !requestedWhenInUse -> {
                requestedWhenInUse = true
                requestWhenInUse()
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
        requestedWhenInUse = false
        isCollecting = false
        stopUpdates()
    }

    private fun failAuthorization(error: DeviceLocationError) {
        val callback = onError
        // Only an initial refusal may clean up a newly created, empty route.
        // Losing access after sampling began must preserve that route.
        val failure = if (isCollecting) DeviceLocationError.LOCATION_PERMISSION_REVOKED else error
        stop()
        callback?.invoke(failure)
    }
}
