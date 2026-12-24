package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlin.time.Instant
import platform.Foundation.timeIntervalSince1970
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLErrorDenied
import platform.CoreLocation.kCLErrorDomain
import platform.CoreLocation.kCLLocationAccuracyNearestTenMeters
import platform.Foundation.NSError
import platform.Foundation.NSUUID
import platform.darwin.NSObject

// Retained until each one-shot request finishes because CLLocationManager holds its delegate weakly.
private val activeOneShotLocationDelegates = mutableSetOf<NSObject>()

@Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest = remember {
    OneShotLocationRequest { onResult ->
        val delegate = OneShotLocationDelegate(onResult)
        activeOneShotLocationDelegates.add(delegate)
        delegate.start()
        delegate::cancel
    }
}

@OptIn(ExperimentalForeignApi::class)
private class OneShotLocationDelegate(
    private val onResult: (OneShotLocationResult) -> Unit,
) : NSObject(), CLLocationManagerDelegateProtocol {
    private val manager = CLLocationManager()
    private var finished = false

    init {
        manager.delegate = this
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    fun start() {
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways ->
                manager.requestLocation()
            kCLAuthorizationStatusNotDetermined -> manager.requestWhenInUseAuthorization()
            else -> finish(OneShotLocationResult(error = DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED))
        }
    }

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
        if (finished) return
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways -> manager.requestLocation()
            kCLAuthorizationStatusNotDetermined -> Unit
            else -> finish(OneShotLocationResult(error = DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED))
        }
    }

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        // CoreLocation orders locations chronologically; take the newest sample.
        val location = didUpdateLocations.filterIsInstance<CLLocation>().lastOrNull() ?: return
        if (location.horizontalAccuracy < 0.0) {
            finish(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            return
        }
        val coordinate = location.coordinate.useContents { latitude to longitude }
        finish(
            OneShotLocationResult(
                sample = DeviceLocationSample(
                    clientSampleId = NSUUID().UUIDString,
                    recordedAt = Instant.fromEpochMilliseconds((location.timestamp.timeIntervalSince1970 * 1000).toLong()).toString(),
                    latitude = coordinate.first,
                    longitude = coordinate.second,
                    accuracyMeters = location.horizontalAccuracy,
                    altitudeMeters = location.altitude.takeIf { location.verticalAccuracy >= 0.0 },
                    speedMetersPerSecond = location.speed.takeIf { it >= 0.0 },
                    headingDegrees = location.course.takeIf { it >= 0.0 }?.rem(360.0),
                )
            )
        )
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
        val reason = if (didFailWithError.domain == kCLErrorDomain && didFailWithError.code == kCLErrorDenied) {
            DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED
        } else {
            DeviceLocationError.GPS_PROVIDER_UNAVAILABLE
        }
        finish(OneShotLocationResult(error = reason))
    }

    private fun finish(result: OneShotLocationResult) {
        if (finished) return
        cancel()
        onResult(result)
    }

    fun cancel() {
        if (finished) return
        finished = true
        manager.delegate = null
        manager.stopUpdatingLocation()
        activeOneShotLocationDelegates.remove(this)
    }
}
