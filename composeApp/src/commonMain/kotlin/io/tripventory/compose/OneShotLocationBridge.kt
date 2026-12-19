package io.tripventory.compose

/** One user-triggered location result. Either a sample or a stable platform error, never a stored position. */
data class OneShotLocationResult(
    val sample: DeviceLocationSample? = null,
    val error: DeviceLocationError? = null,
)

/**
 * Starts one location request only when invoked; the caller consumes the position once and never records it.
 * Returns an idempotent cancellation function. A cancelled request must not publish a result.
 */
fun interface OneShotLocationRequest {
    operator fun invoke(onResult: (OneShotLocationResult) -> Unit): () -> Unit
}

@androidx.compose.runtime.Composable
expect fun rememberOneShotLocation(): OneShotLocationRequest
