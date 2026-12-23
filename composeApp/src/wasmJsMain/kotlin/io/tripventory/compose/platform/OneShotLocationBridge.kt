package io.tripventory.compose

import kotlin.time.Instant

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(onSample, onError) => {
  if (typeof navigator === 'undefined' || !navigator.geolocation) { onError(); return; }
  navigator.geolocation.getCurrentPosition(
    (position) => {
      const c = position.coords;
      onSample(c.latitude, c.longitude, c.accuracy, position.timestamp, c.speed ?? NaN, c.heading ?? NaN, c.altitude ?? NaN);
    },
    () => onError(),
    { enableHighAccuracy: false, timeout: 10000, maximumAge: 5000 }
  );
}""")
private external fun browserOneShotLocation(
    onSample: (Double, Double, Double, Double, Double, Double, Double) -> Unit,
    onError: () -> Unit,
)

@androidx.compose.runtime.Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest = androidx.compose.runtime.remember {
    OneShotLocationRequest { onResult ->
        var cancelled = false
        browserOneShotLocation(
            onSample = { latitude, longitude, accuracy, timestamp, speed, course, altitude ->
                if (!cancelled) onResult(
                    OneShotLocationResult(
                        sample = DeviceLocationSample(
                            clientSampleId = "browser-one-shot",
                            recordedAt = Instant.fromEpochMilliseconds(timestamp.toLong()).toString(),
                            altitudeMeters = altitude.takeIf { it.isFinite() },
                            speedMetersPerSecond = speed.takeIf { it.isFinite() },
                            headingDegrees = course.takeIf { it.isFinite() },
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
