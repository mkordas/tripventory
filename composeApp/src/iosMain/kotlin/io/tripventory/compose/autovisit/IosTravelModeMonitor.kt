package io.tripventory.compose.autovisit

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLCircularRegion
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationCoordinate2DMake
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.CLRegion
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.CoreLocation.kCLLocationAccuracyHundredMeters
import platform.Foundation.NSError
import platform.Foundation.timeIntervalSince1970
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.darwin.NSObject
import kotlin.time.Clock

/**
 * iOS Travel Mode region monitoring and foreground location source (TV-823 / AP03).
 *
 * Strictly enforces the iOS OS limit (<= 18 monitored place regions + 1 re-arm slot, leaving headroom
 * below the 20-region CoreLocation ceiling), bounded verification bursts, expiry, and revocation.
 */
@OptIn(ExperimentalForeignApi::class)
class IosTravelModeMonitor : TravelModePlatform, LocationSource {
    private val manager = CLLocationManager()
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var planJob: Job? = null
    private var activeConsent: AutoVisitConsent? = null
    private var foregroundCallback: ((AutoVisitSample, () -> Boolean) -> Unit)? = null
    private var activePlan: TravelModePlan? = null
    private var burstActive = false
    private var burstSamples = 0
    private var burstDeadlineMs = 0L

    private val delegate = Delegate(
        onEnter = { region -> handleRegionEnter(region) },
        onExit = { _ -> Unit },
        onLocations = { locs -> handleLocations(locs) },
        onError = { _ -> Unit }
    )

    init {
        manager.delegate = delegate
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = true
    }

    override fun requestPermissions() {
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusNotDetermined, kCLAuthorizationStatusAuthorizedWhenInUse -> manager.requestAlwaysAuthorization()
            else -> Unit
        }
    }

    override fun apply(consent: AutoVisitConsent?) {
        planJob?.cancel()
        planJob = null
        activeConsent = consent
        if (consent == null || consent.backgroundEndsAtMs == null) {
            manager.allowsBackgroundLocationUpdates = false
            stopMonitoring()
            stopBurst()
            activePlan = null
            return
        }
        val nowMs = Clock.System.now().toEpochMilliseconds()
        if (nowMs >= consent.backgroundEndsAtMs) {
            manager.allowsBackgroundLocationUpdates = false
            stopMonitoring()
            stopBurst()
            return
        }
        manager.allowsBackgroundLocationUpdates = true
        val anchor = manager.location
        if (anchor != null) {
            val (lat, lon) = anchor.coordinate.useContents { latitude to longitude }
            planJob = monitorScope.launch {
                val plan = AutoVisitRuntime.headless()?.planTravelMode(lat, lon)
                if (plan != null && activeConsent?.backgroundEndsAtMs == consent.backgroundEndsAtMs) {
                    applyPlan(plan)
                }
            }
        }
    }

    fun applyPlan(plan: TravelModePlan) {
        stopMonitoring()
        activePlan = plan
        val budget = plan.regions.take(MAX_PLACE_REGIONS)
        budget.forEachIndexed { idx, region ->
            val clRegion = CLCircularRegion(
                center = CLLocationCoordinate2DMake(region.latitude, region.longitude),
                radius = region.radiusM.coerceIn(150.0, 100_000.0),
                identifier = "tv_place_$idx"
            )
            clRegion.notifyOnEntry = true
            clRegion.notifyOnExit = false
            manager.startMonitoringForRegion(clRegion)
        }
        plan.rearm?.let { rearm ->
            val clRearm = CLCircularRegion(
                center = CLLocationCoordinate2DMake(rearm.latitude, rearm.longitude),
                radius = rearm.radiusM.coerceIn(150.0, 100_000.0),
                identifier = "tv_rearm"
            )
            clRearm.notifyOnEntry = false
            clRearm.notifyOnExit = true
            manager.startMonitoringForRegion(clRearm)
        }
    }

    override fun start(onSample: (AutoVisitSample, () -> Boolean) -> Unit) {
        foregroundCallback = onSample
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 15.0
        manager.startUpdatingLocation()
    }

    override fun stop() {
        foregroundCallback = null
        if (!burstActive) manager.stopUpdatingLocation()
    }

    private fun stopMonitoring() {
        manager.monitoredRegions.filterIsInstance<CLRegion>().forEach { manager.stopMonitoringForRegion(it) }
    }

    private fun stopBurst() {
        burstActive = false
        burstSamples = 0
        burstDeadlineMs = 0L
        if (foregroundCallback == null) manager.stopUpdatingLocation()
    }

    private fun handleRegionEnter(region: CLRegion) {
        val consent = activeConsent ?: return
        val endsAt = consent.backgroundEndsAtMs ?: return
        val nowMs = Clock.System.now().toEpochMilliseconds()
        if (nowMs >= endsAt) {
            apply(null)
            return
        }
        if (!region.identifier.startsWith("tv_place_")) return
        burstActive = true
        burstSamples = 0
        burstDeadlineMs = nowMs + MAX_BURST_MS
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 5.0
        manager.startUpdatingLocation()
    }

    private fun handleLocations(locations: List<*>) {
        val nowMs = Clock.System.now().toEpochMilliseconds()
        if (burstActive && (nowMs >= burstDeadlineMs || burstSamples >= MAX_BURST_SAMPLES)) {
            stopBurst()
        }
        val allowed = CLLocationManager.authorizationStatus() == kCLAuthorizationStatusAuthorizedAlways ||
            CLLocationManager.authorizationStatus() == kCLAuthorizationStatusAuthorizedWhenInUse
        locations.filterIsInstance<CLLocation>().forEach { loc ->
            if (loc.horizontalAccuracy < 0.0) return@forEach
            if (burstActive) {
                burstSamples++
                if (burstSamples >= MAX_BURST_SAMPLES) stopBurst()
            }
            val coord = loc.coordinate.useContents { latitude to longitude }
            val fixMs = (loc.timestamp.timeIntervalSince1970 * 1000.0).toLong().takeIf { it > 0L } ?: nowMs
            val sample = AutoVisitSample(
                latitude = coord.first,
                longitude = coord.second,
                accuracyM = loc.horizontalAccuracy,
                speedMps = loc.speed.takeIf { it >= 0.0 },
                sampleEpochMs = fixMs,
                receivedEpochMs = nowMs,
                isMock = false
            )
            val cb = foregroundCallback ?: return@forEach
            cb(sample) { allowed && foregroundCallback != null }
        }
        if (burstActive && foregroundCallback == null && nowMs >= burstDeadlineMs) stopBurst()
    }

    private class Delegate(
        private val onEnter: (CLRegion) -> Unit,
        private val onExit: (CLRegion) -> Unit,
        private val onLocations: (List<*>) -> Unit,
        private val onError: (NSError) -> Unit
    ) : NSObject(), CLLocationManagerDelegateProtocol {
        @ObjCSignatureOverride
        override fun locationManager(manager: CLLocationManager, didEnterRegion: CLRegion) = onEnter(didEnterRegion)
        @ObjCSignatureOverride
        override fun locationManager(manager: CLLocationManager, didExitRegion: CLRegion) = onExit(didExitRegion)
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) = onLocations(didUpdateLocations)
        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) = onError(didFailWithError)
    }

    companion object {
        /** Leaves headroom inside iOS CoreLocation's 20-region limit for re-arm + flight landing fences. */
        const val MAX_PLACE_REGIONS = 18
        const val MAX_BURST_SAMPLES = 8
        const val MAX_BURST_MS = 60_000L
    }
}
