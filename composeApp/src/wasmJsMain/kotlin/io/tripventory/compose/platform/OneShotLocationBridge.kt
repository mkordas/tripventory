package io.tripventory.compose

import kotlin.time.Instant

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(onSample, onError) => {
  if (typeof navigator === 'undefined' || !navigator.geolocation) { onError(2); return; }
  navigator.geolocation.getCurrentPosition(
    (position) => {
      const c = position.coords;
      onSample(c.latitude, c.longitude, c.accuracy, position.timestamp, c.speed ?? NaN, c.heading ?? NaN, c.altitude ?? NaN);
    },
    (error) => onError(error.code),
    { enableHighAccuracy: true, timeout: 10000, maximumAge: 5000 }
  );
}""")
private external fun browserOneShotLocation(
    onSample: (Double, Double, Double, Double, Double, Double, Double) -> Unit,
    onError: (Int) -> Unit,
)

@androidx.compose.runtime.Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest {
    val blocked = LocalDemoPrivateActionsBlocked.current
    return androidx.compose.runtime.remember(blocked) {
        if (blocked) OneShotLocationRequest { onResult ->
            onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            val cancel: () -> Unit = {}
            cancel
        } else OneShotLocationRequest { onResult ->
        var cancelled = false
        browserOneShotLocation(
            onSample = { latitude, longitude, accuracy, timestamp, speed, course, altitude ->
                if (!cancelled) onResult(
                    OneShotLocationResult(
                        sample = DeviceLocationSample(
                            clientSampleId = "browser-one-shot",
                            recordedAt = Instant.fromEpochMilliseconds(timestamp.toLong()).toString(),
                            altitudeMeters = altitude.takeIf { it.isFinite() },
                            speedMetersPerSecond = speed.takeIf { it.isFinite() && it >= 0.0 },
                            headingDegrees = course.takeIf { it.isFinite() && it >= 0.0 }?.rem(360.0),
                            latitude = latitude,
                            longitude = longitude,
                            accuracyMeters = accuracy,
                        )
                    )
                )
            },
            onError = { code ->
                val reason = if (code == 1) DeviceLocationError.LOCATION_PERMISSION_REVOKED
                    else DeviceLocationError.GPS_PROVIDER_UNAVAILABLE
                if (!cancelled) onResult(OneShotLocationResult(error = reason))
            },
        )
            val cancel: () -> Unit = { cancelled = true }
            cancel
        }
    }
}
