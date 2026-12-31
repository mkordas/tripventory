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
import platform.Foundation.NSError
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSUUID
import platform.darwin.NSObject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Uses Core Location directly from Kotlin/Native. No route/business logic lives in the Swift host. */
@OptIn(ExperimentalForeignApi::class)
class IosDeviceLocationRecorder : DeviceLocationRecorder {
    private val manager = CLLocationManager()
    private var sampleCallback: ((DeviceLocationSample) -> Unit)? = null
    private var errorCallback: ((DeviceLocationError) -> Unit)? = null
    private var updating = false
    private var startedAtIso8601: String = ""

    // Keep an NSObject-based Objective-C delegate separate from the Kotlin recorder implementation.
    private val delegate = LocationManagerDelegate(
        onLocations = ::handleLocations,
        onFailure = { errorCallback?.invoke(DeviceLocationError.PLATFORM_ERROR) },
        onAuthorizationChanged = ::handleAuthorizationChanged
    )

    init {
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 10.0
        manager.pausesLocationUpdatesAutomatically = false
        manager.showsBackgroundLocationIndicator = true
    }

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        if (sampleCallback != null) return
        sampleCallback = onSample
        errorCallback = onError
        startedAtIso8601 = Clock.System.now().minus(30.seconds).toString().toIso8601Seconds()
        if (CLLocationManager.authorizationStatus() == kCLAuthorizationStatusNotDetermined) {
            manager.requestWhenInUseAuthorization()
        } else {
            handleAuthorizationChanged()
        }
    }

    override fun stop() {
        sampleCallback = null
        errorCallback = null
        startedAtIso8601 = ""
        updating = false
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
    }

    private fun handleLocations(locations: List<*>) {
        locations.filterIsInstance<CLLocation>().forEach { location ->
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

    private fun handleAuthorizationChanged() {
        // Core Location also calls the delegate on initialization and after unrelated Settings changes.
        if (sampleCallback == null) return
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedAlways, kCLAuthorizationStatusAuthorizedWhenInUse -> {
                if (updating) return
                // A visible, user-started session can continue with When In Use access while the screen is locked.
                updating = true
                manager.allowsBackgroundLocationUpdates = true
                manager.startUpdatingLocation()
            }
            kCLAuthorizationStatusNotDetermined -> if (updating) failAuthorization(DeviceLocationError.LOCATION_PERMISSION_REVOKED)
            kCLAuthorizationStatusDenied -> failAuthorization(DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED)
            else -> failAuthorization(DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED)
        }
    }

    private fun failAuthorization(initialError: DeviceLocationError) {
        val report = errorCallback
        // Only an initial refusal may trigger cleanup of a newly created, empty route.
        val error = if (updating) DeviceLocationError.LOCATION_PERMISSION_REVOKED else initialError
        stop()
        report?.invoke(error)
    }

    private fun NSDate.toUtcIso8601(): String = NSISO8601DateFormatter().stringFromDate(this)

    private fun String.toIso8601Seconds(): String = substringBefore('.').removeSuffix("Z") + "Z"

    private class LocationManagerDelegate(
        private val onLocations: (List<*>) -> Unit,
        private val onFailure: (NSError) -> Unit,
        private val onAuthorizationChanged: () -> Unit
    ) : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            onLocations(didUpdateLocations)
        }

        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
            onFailure(didFailWithError)
        }

        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
            onAuthorizationChanged()
        }
    }
}
