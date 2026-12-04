package io.tripventory.compose

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreLocation.CLAuthorizationStatus
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSObject
import platform.Foundation.NSTimeZone
import platform.Foundation.NSUUID

/** Uses Core Location directly from Kotlin/Native. No route/business logic lives in the Swift host. */
@OptIn(ExperimentalForeignApi::class)
class IosDeviceLocationRecorder : NSObject(), DeviceLocationRecorder, CLLocationManagerDelegateProtocol {
    private val manager = CLLocationManager()
    private var sampleCallback: ((DeviceLocationSample) -> Unit)? = null
    private var errorCallback: ((DeviceLocationError) -> Unit)? = null
    private var startedAtEpochSeconds: Double = 0.0

    init {
        manager.delegate = this
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 10.0
        manager.allowsBackgroundLocationUpdates = true
        manager.pausesLocationUpdatesAutomatically = false
        manager.showsBackgroundLocationIndicator = true
    }

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        sampleCallback = onSample
        errorCallback = onError
        startedAtEpochSeconds = NSDate().timeIntervalSince1970 - 30.0
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedAlways -> manager.startUpdatingLocation()
            kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusNotDetermined -> manager.requestAlwaysAuthorization()
            kCLAuthorizationStatusDenied -> onError(DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED)
            else -> onError(DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED)
        }
    }

    override fun stop() {
        manager.stopUpdatingLocation()
        sampleCallback = null
        errorCallback = null
    }

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        didUpdateLocations.filterIsInstance<CLLocation>().forEach { location ->
            if (location.horizontalAccuracy < 0.0) return@forEach
            if (location.timestamp.timeIntervalSince1970 < startedAtEpochSeconds) return@forEach
            sampleCallback?.invoke(
                DeviceLocationSample(
                    clientSampleId = NSUUID().UUIDString,
                    recordedAt = location.timestamp.toUtcIso8601(),
                    latitude = location.coordinate.latitude,
                    longitude = location.coordinate.longitude,
                    accuracyMeters = location.horizontalAccuracy,
                    altitudeMeters = location.altitude,
                    speedMetersPerSecond = location.speed.takeIf { it >= 0.0 },
                    headingDegrees = location.course.takeIf { it >= 0.0 }?.rem(360.0)
                )
            )
        }
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: platform.Foundation.NSError) {
        errorCallback?.invoke(DeviceLocationError.PLATFORM_ERROR)
    }

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedAlways -> manager.startUpdatingLocation()
            kCLAuthorizationStatusAuthorizedWhenInUse -> manager.requestAlwaysAuthorization()
            kCLAuthorizationStatusDenied -> errorCallback?.invoke(DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED)
            else -> Unit
        }
    }

    private fun NSDate.toUtcIso8601(): String {
        val formatter = NSDateFormatter()
        formatter.locale = NSLocale(localeIdentifier = "en_US_POSIX")
        formatter.timeZone = NSTimeZone.timeZoneForSecondsFromGMT(0)
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        return formatter.stringFromDate(this)
    }
}
