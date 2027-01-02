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
import platform.CoreLocation.kCLErrorDenied
import platform.CoreLocation.kCLErrorDomain
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.NSUUID
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Uses Core Location directly from Kotlin/Native. No route/business logic lives in the Swift host. */
@OptIn(ExperimentalForeignApi::class)
class IosDeviceLocationRecorder : DeviceLocationRecorder {
    private val manager = CLLocationManager()
    private var startedAtIso8601: String = ""
    // All Core Location callbacks run on the manager's initialization runloop.
    // Initial/passive callbacks are harmless until an explicit trip starts.
    private val session = IosTripRecordingSession(
        requestAlways = { manager.requestAlwaysAuthorization() },
        startUpdates = { manager.startUpdatingLocation() },
        stopUpdates = {
            startedAtIso8601 = ""
            manager.stopUpdatingLocation()
        },
    )

    // Keep an NSObject-based Objective-C delegate separate from the Kotlin recorder implementation.
    private val delegate = LocationManagerDelegate(
        onLocations = ::handleLocations,
        onFailure = { error ->
            if (error.domain == kCLErrorDomain && error.code == kCLErrorDenied) {
                session.authorizationChanged(IosTripAuthorization.DENIED)
            } else session.reportError(DeviceLocationError.PLATFORM_ERROR)
        },
        onAuthorizationChanged = ::handleAuthorizationChanged
    )

    init {
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 10.0
        manager.allowsBackgroundLocationUpdates = true
        manager.pausesLocationUpdatesAutomatically = false
        manager.showsBackgroundLocationIndicator = true
    }

    override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
        session.begin(onSample, onError)
        startedAtIso8601 = Clock.System.now().minus(30.seconds).toString().toIso8601Seconds()
        handleAuthorizationChanged()
    }

    override fun stop() {
        session.stop()
    }

    private fun handleLocations(locations: List<*>) {
        if (!session.isCollecting) return
        locations.filterIsInstance<CLLocation>().forEach { location ->
            if (location.horizontalAccuracy < 0.0) return@forEach
            val recordedAt = location.timestamp.toUtcIso8601()
            if (recordedAt.toIso8601Seconds() < startedAtIso8601) return@forEach
            val coordinate = location.coordinate.useContents { latitude to longitude }
            val nowMs = Clock.System.now().toEpochMilliseconds()
            val sampleAgeMs = (nowMs - (location.timestamp.timeIntervalSince1970 * 1000.0).toLong()).coerceAtLeast(0L)
            session.deliver(
                DeviceLocationSample(
                    clientSampleId = NSUUID().UUIDString,
                    recordedAt = recordedAt,
                    latitude = coordinate.first,
                    longitude = coordinate.second,
                    accuracyMeters = location.horizontalAccuracy,
                    altitudeMeters = location.altitude,
                    speedMetersPerSecond = location.speed.takeIf { it >= 0.0 },
                    headingDegrees = location.course.takeIf { it >= 0.0 }?.rem(360.0),
                    ageMillis = sampleAgeMs.takeIf { it in 0L..600_000L && nowMs > 0L },
                    isMock = false
                )
            )
        }
    }

    private fun handleAuthorizationChanged() {
        session.authorizationChanged(when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedAlways -> IosTripAuthorization.ALWAYS
            kCLAuthorizationStatusAuthorizedWhenInUse -> IosTripAuthorization.WHEN_IN_USE
            kCLAuthorizationStatusNotDetermined -> IosTripAuthorization.NOT_DETERMINED
            kCLAuthorizationStatusDenied -> IosTripAuthorization.DENIED
            else -> IosTripAuthorization.RESTRICTED
        })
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
