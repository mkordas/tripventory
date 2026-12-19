package io.tripventory.compose

@androidx.compose.runtime.Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest = androidx.compose.runtime.remember {
    OneShotLocationRequest {
        it(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
        val cancel: () -> Unit = {}
        cancel
    }
}
