package io.tripventory.compose

import kotlin.time.Clock

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(onSample, onError) => {
  if (typeof navigator === 'undefined' || !navigator.geolocation) { onError(); return; }
  navigator.geolocation.getCurrentPosition(
    (position) => {
      const c = position.coords;
      onSample(c.latitude, c.longitude, c.accuracy);
    },
    () => onError(),
    { enableHighAccuracy: false, timeout: 10000, maximumAge: 60000 }
  );
}""")
private external fun browserOneShotLocation(
    onSample: (Double, Double, Double) -> Unit,
    onError: () -> Unit,
)

@androidx.compose.runtime.Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest = androidx.compose.runtime.remember {
    OneShotLocationRequest { onResult ->
        var cancelled = false
        browserOneShotLocation(
            onSample = { latitude, longitude, accuracy ->
                if (!cancelled) onResult(
                    OneShotLocationResult(
                        sample = DeviceLocationSample(
                            clientSampleId = "browser-one-shot",
                            recordedAt = Clock.System.now().toString(),
                            latitude = latitude,
                            longitude = longitude,
                            accuracyMeters = accuracy,
                        )
                    )
                )
            },
            onError = {
                if (!cancelled) onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            },
        )
        val cancel: () -> Unit = { cancelled = true }
        cancel
    }
}
