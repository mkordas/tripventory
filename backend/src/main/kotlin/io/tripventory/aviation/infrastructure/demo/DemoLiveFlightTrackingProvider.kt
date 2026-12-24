package io.tripventory.aviation.infrastructure.demo

import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightObservation
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.TrackPointSnapshot
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic synthetic tracking provider for local demo & E2E verification ONLY.
 * Activated strictly when `tripventory.local.demo-data.enabled=true` and AeroDataBox is disabled.
 * Always tags observations with [providerCode] = `"DEMO_SYNTHETIC"` so synthetic data is never
 * confused with live real-world telemetry.
 */
class DemoLiveFlightTrackingProvider(
    private val clock: Clock = Clock.systemUTC()
) : LiveFlightTrackingProvider {
    override val providerCode: String = "DEMO_SYNTHETIC"
    override val enabled: Boolean = true

    override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
        if (context.flightStatus == "CANCELLED") return null
        val origin = context.origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } ?: return null
        val destination = context.destination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } ?: return null
        val dep = context.scheduledDepartureAt
        val arr = context.scheduledArrivalAt
        val durationSec = Duration.between(dep, arr).seconds
        if (durationSec <= 60) return null

        val now = clock.instant()
        val seed = abs(context.key.cacheKey().hashCode())
        val isCompleted = context.flightStatus == "COMPLETED" || context.flightStatus == "DIVERTED" || now >= arr

        val points = if (isCompleted) {
            generateTrack(origin, destination, dep, arr, maxFraction = 1.0, sampleCount = 36, seed = seed)
        } else if (now.isAfter(dep)) {
            val fraction = (Duration.between(dep, now).seconds.toDouble() / durationSec.toDouble()).coerceIn(0.02, 0.98)
            generateTrack(origin, destination, dep, arr, maxFraction = fraction, sampleCount = 24, seed = seed)
        } else {
            emptyList()
        }

        val latest = points.lastOrNull()
        val status = when {
            context.flightStatus == "DIVERTED" -> "DIVERTED"
            isCompleted -> "ARRIVED"
            now.isAfter(dep) -> "ENROUTE"
            else -> "EXPECTED"
        }

        return LiveFlightObservation(
            providerCode = providerCode,
            operationalStatus = status,
            latitude = latest?.latitude,
            longitude = latest?.longitude,
            altitudeMeters = latest?.altitudeMeters,
            groundSpeedKmh = latest?.groundSpeedKmh,
            headingDegrees = latest?.headingDegrees,
            verticalSpeedMps = latest?.verticalSpeedMps,
            observedAt = if (isCompleted) arr else latest?.recordedAt,
            revisedDepartureAt = if (isCompleted) null else dep,
            revisedArrivalAt = if (isCompleted) null else arr,
            runwayDepartureAt = if (isCompleted || now.isAfter(dep)) dep.plusSeconds(300) else null,
            runwayArrivalAt = if (isCompleted) arr.minusSeconds(120) else null,
            aircraftRegistration = "SYN-${(seed % 900) + 100}",
            historicalTrack = points
        )
    }

    private fun generateTrack(
        origin: GeoCoordinate,
        destination: GeoCoordinate,
        departure: Instant,
        arrival: Instant,
        maxFraction: Double,
        sampleCount: Int,
        seed: Int
    ): List<TrackPointSnapshot> {
        val totalSec = Duration.between(departure, arrival).seconds.coerceAtLeast(60)
        val cruiseAlt = 10_200 + (seed % 4) * 450
        val cruiseSpeed = 780 + (seed % 5) * 24
        val arcBendSign = if (seed % 2 == 0) 1.0 else -1.0
        val arcBendDeg = 0.35 + (seed % 3) * 0.25

        return (0..sampleCount).map { i ->
            val f = (i.toDouble() / sampleCount.toDouble()) * maxFraction
            val (basePos, heading) = FlightJourneyEngine.interpolateGreatCircle(origin, destination, f)
            // Subtle airway deviation curve so recorded trajectory is visibly organic yet realistic.
            val bend = sin(f * PI) * arcBendDeg * arcBendSign
            val lat = (basePos.latitude + bend * 0.55).coerceIn(-89.0, 89.0)
            var lon = basePos.longitude + bend * 0.85
            if (lon > 180.0) lon -= 360.0
            if (lon < -180.0) lon += 360.0

            val altitude = when {
                f < 0.14 -> (cruiseAlt * (f / 0.14)).toInt()
                f > 0.84 -> (cruiseAlt * ((1.0 - f) / 0.16).coerceAtLeast(0.0)).toInt()
                else -> cruiseAlt
            }.coerceAtLeast(0)

            val speed = when {
                f < 0.08 -> (290 + (cruiseSpeed - 290) * (f / 0.08)).toInt()
                f > 0.90 -> (cruiseSpeed * ((1.0 - f) / 0.10).coerceAtLeast(0.0)).toInt()
                else -> cruiseSpeed
            }.coerceAtLeast(0)

            val vSpeed = when {
                f < 0.14 -> 10.5
                f > 0.84 -> -8.2
                else -> 0.0
            }

            TrackPointSnapshot(
                recordedAt = departure.plusSeconds((totalSec * f).toLong()),
                latitude = lat,
                longitude = lon,
                altitudeMeters = altitude,
                groundSpeedKmh = speed,
                headingDegrees = heading,
                verticalSpeedMps = vSpeed
            )
        }
    }
}
