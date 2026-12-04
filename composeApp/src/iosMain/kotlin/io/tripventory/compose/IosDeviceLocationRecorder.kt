package io.tripventory.compose

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSDate
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSUUID
import platform.darwin.NSObject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Uses Core Location directly from Kotlin/Native. No route/business logic lives in the Swift host. */
@OptIn(ExperimentalForeignApi::class)
class IosDeviceLocationRecorder : NSObject(), DeviceLocationRecorder, CLLocationManagerDelegateProtocol {
    private val manager = CLLocationManager()
    private var sampleCallback: ((DeviceLocationSample) -> Unit)? = null
    private var errorCallback: ((DeviceLocationError) -> Unit)? = null
    private var startedAtIso8601: String = ""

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
        startedAtIso8601 = Clock.System.now().minus(30.seconds).toString().toIso8601Seconds()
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
        startedAtIso8601 = ""
    }

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        didUpdateLocations.filterIsInstance<CLLocation>().forEach { location ->
            if (location.horizontalAccuracy < 0.0) return@forEach
            val recordedAt = location.timestamp.toUtcIso8601()
            if (recordedAt.toIso8601Seconds() < startedAtIso8601) return@forEach
            val coordinate = location.coordinate.useContents { latitude to longitude }
            sampleCallback?.invoke(
                DeviceLocationSample(
                    clientSampleId = NSUUID().UUIDString,
                    recordedAt = recordedAt,
                    latitude = coordinate.first,
                    longitude = coordinate.second,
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

    private fun NSDate.toUtcIso8601(): String = NSISO8601DateFormatter().stringFromDate(this)

    private fun String.toIso8601Seconds(): String = substringBefore('.').removeSuffix("Z") + "Z"
}
