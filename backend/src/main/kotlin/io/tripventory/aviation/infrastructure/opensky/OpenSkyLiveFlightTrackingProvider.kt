package io.tripventory.aviation.infrastructure.opensky

import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightObservation
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.TrackPointSnapshot
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * OpenSky Network REST integration. Operational use requires a prior written agreement from OpenSky
 * (https://opensky-network.org/about/terms-of-use), including internal or non-profit deployments.
 * Live observations require a fresh exact callsign in a bounded window. Historical tracks require
 * one exact route/callsign and matching visibility times; ADS-B visibility is not a runway milestone.
 */
class OpenSkyLiveFlightTrackingProvider(
    private val client: OpenSkyClient,
    private val airlineLookup: AirlineIcaoLookup,
    private val clock: Clock = Clock.systemUTC()
) : LiveFlightTrackingProvider {
    override val providerCode: String = PROVIDER_CODE
    override val enabled: Boolean = true

    private val icaoCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_CACHED_ICAO24
    }

    override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
        val candidates = airlineLookup.candidateCallsigns(context.key.flightNumber)
        val now = clock.instant()
        if (candidates.isEmpty()) return null
        return when {
            context.historical || context.flightStatus == "COMPLETED" -> fetchHistorical(context, candidates, now)
            context.flightStatus == "CANCELLED" ||
                now.isBefore(context.scheduledDepartureAt.minus(LIVE_PRE_DEPARTURE)) ||
                now.isAfter(context.scheduledArrivalAt.plus(LIVE_POST_ARRIVAL)) -> null
            else -> fetchLive(context, candidates, now)
        }
    }

    private fun fetchHistorical(
        context: LiveFlightLookupContext,
        candidates: Set<String>,
        now: Instant
    ): LiveFlightObservation? {
        val originIcao = context.origin?.icaoCode ?: return null
        val destIcao = context.destination?.icaoCode ?: return null
        // A delayed or diverted leg must be matched to recorded times when known;
        // the scheduled identity remains unchanged, and unknown actuals stay scheduled.
        val dep = context.actualDepartureAt ?: context.scheduledDepartureAt
        val arr = context.actualArrivalAt ?: context.scheduledArrivalAt
        if (!arr.isAfter(dep)) return null
        val begin = dep.minus(HISTORICAL_TOLERANCE).epochSecond
        val end = dep.plus(HISTORICAL_TOLERANCE).epochSecond
        val payload = client.get { builder ->
            builder.path("/flights/departure")
                .queryParam("airport", originIcao)
                .queryParam("begin", begin)
                .queryParam("end", end)
                .build()
        } ?: return null
        if (!payload.isArray) return null
        val matches = payload.mapNotNull { entry ->
            val icao24 = textField(entry, "icao24")?.lowercase()?.takeIf(ICAO24::matches) ?: return@mapNotNull null
            val callsign = normalizeCallsign(textField(entry, "callsign")) ?: return@mapNotNull null
            val first = longField(entry, "firstSeen") ?: return@mapNotNull null
            val last = longField(entry, "lastSeen") ?: return@mapNotNull null
            if (callsign !in candidates || textField(entry, "estDepartureAirport")?.uppercase() != originIcao ||
                textField(entry, "estArrivalAirport")?.uppercase() != destIcao ||
                first !in begin..end || last <= first || last > now.epochSecond ||
                last !in arr.minus(HISTORICAL_TOLERANCE).epochSecond..arr.plus(HISTORICAL_TOLERANCE).epochSecond
            ) return@mapNotNull null
            HistoricalFlightRecord(icao24, callsign, first, last)
        }.distinct()
        val matched = matches.singleOrNull() ?: return null
        val points = fetchTrack(matched)
        if (points.isEmpty()) return null
        // Recorded position visibility does not prove remotely observed takeoff, landing or arrival.
        return LiveFlightObservation(providerCode = PROVIDER_CODE, historicalTrack = points)
    }

    private fun fetchLive(
        context: LiveFlightLookupContext,
        candidates: Set<String>,
        now: Instant
    ): LiveFlightObservation? {
        val cacheKey = context.key.cacheKey()
        val cachedIcao24 = getCachedIcao24(cacheKey)
        val matched = if (cachedIcao24 != null) {
            val payload = client.get { builder ->
                builder.path("/states/all")
                    .queryParam("icao24", cachedIcao24)
                    .build()
            }
            val found = matchedStates(payload, context, candidates, now)
                ?.singleOrNull { it.icao24 == cachedIcao24 }
            if (found == null) {
                evictIcao24(cacheKey)
            }
            found
        } else {
            findLiveStateInBoundingBox(context, candidates, now)
        } ?: return null

        cacheIcao24(cacheKey, matched.icao24)
        return LiveFlightObservation(
            providerCode = PROVIDER_CODE,
            operationalStatus = if (matched.onGround == false) "ENROUTE" else null,
            latitude = matched.latitude,
            longitude = matched.longitude,
            altitudeMeters = matched.altitudeMeters,
            groundSpeedKmh = matched.groundSpeedKmh,
            headingDegrees = matched.headingDegrees,
            verticalSpeedMps = matched.verticalSpeedMps,
            observedAt = matched.observedAt
        )
    }

    private fun findLiveStateInBoundingBox(
        context: LiveFlightLookupContext,
        candidates: Set<String>,
        now: Instant
    ): LiveStateVector? {
        val origin = context.origin ?: return null
        val dest = context.destination ?: return null
        val originCoord = GeoCoordinate.fromNullable(origin.latitude, origin.longitude) ?: return null
        val destCoord = GeoCoordinate.fromNullable(dest.latitude, dest.longitude) ?: return null

        val totalSeconds = Duration.between(context.scheduledDepartureAt, context.scheduledArrivalAt).seconds
        val fraction = if (totalSeconds > 0L) {
            val elapsed = Duration.between(context.scheduledDepartureAt, now).seconds.toDouble()
            (elapsed / totalSeconds.toDouble()).coerceIn(0.0, 1.0)
        } else {
            0.5
        }
        val estimated = FlightJourneyEngine.interpolateGreatCircle(originCoord, destCoord, fraction).first
        val laMin = (estimated.latitude - BBOX_HALF_LAT).coerceAtLeast(-85.0)
        val laMax = (estimated.latitude + BBOX_HALF_LAT).coerceAtMost(85.0)

        val matches = mutableListOf<LiveStateVector>()
        for ((loMin, loMax) in longitudeBoxes(estimated.longitude)) {
            val payload = client.get { builder ->
                builder.path("/states/all")
                    .queryParam("lamin", formatCoord(laMin))
                    .queryParam("lomin", formatCoord(loMin))
                    .queryParam("lamax", formatCoord(laMax))
                    .queryParam("lomax", formatCoord(loMax))
                    .build()
            }
            // An unavailable or malformed box is not evidence that the other half
            // of an antimeridian split contains no competing callsign.
            val states = matchedStates(payload, context, candidates, now) ?: return null
            matches += states.filter {
                val coord = GeoCoordinate.fromNullable(it.latitude, it.longitude) ?: return@filter false
                io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(estimated, coord) <= LIVE_PROXIMITY_KM
            }
        }
        return matches.distinct().singleOrNull()
    }

    private fun longitudeBoxes(centerLon: Double): List<Pair<Double, Double>> {
        val rawMin = centerLon - BBOX_HALF_LON
        val rawMax = centerLon + BBOX_HALF_LON
        return when {
            rawMin < -180.0 -> listOf(
                -180.0 to rawMax,
                (rawMin + 360.0) to 180.0
            )
            rawMax > 180.0 -> listOf(
                rawMin to 180.0,
                -180.0 to (rawMax - 360.0)
            )
            else -> listOf(rawMin to rawMax)
        }
    }

    private fun matchedStates(
        payload: JsonNode?,
        context: LiveFlightLookupContext,
        candidates: Set<String>,
        now: Instant
    ): List<LiveStateVector>? {
        val states = payload?.path("states") ?: return null
        if (!states.isArray) return null
        val floor = maxOf(now.minus(LIVE_FRESHNESS), context.scheduledDepartureAt.minus(LIVE_PRE_DEPARTURE))
        return states.mapNotNull(::parseStateVector).filter {
            it.callsign in candidates && !it.observedAt.isBefore(floor) && !it.observedAt.isAfter(now)
        }
    }

    private fun parseStateVector(state: JsonNode): LiveStateVector? {
        if (!state.isArray || state.size() < 12) return null
        val icao24 = textValue(state[0])?.lowercase()?.takeIf(ICAO24::matches) ?: return null
        val callsign = normalizeCallsign(textValue(state[1])) ?: return null
        // Last contact may describe non-position messages; never use it to freshen coordinates.
        val timePos = longValue(state[3]) ?: return null
        val lon = doubleValue(state[5]) ?: return null
        val lat = doubleValue(state[6]) ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val baroAlt = doubleValue(state[7])
        val onGround = boolValue(state[8])
        val velocityMps = doubleValue(state[9])
        val trueTrack = doubleValue(state[10])?.takeIf { it in 0.0..360.0 }
        val verticalRate = doubleValue(state[11])
        val geoAlt = if (state.size() > 13) doubleValue(state[13]) else null
        return LiveStateVector(
            icao24 = icao24,
            callsign = callsign,
            latitude = lat,
            longitude = lon,
            altitudeMeters = (baroAlt ?: geoAlt)?.roundToInt(),
            groundSpeedKmh = velocityMps?.takeIf { it >= 0.0 }?.let { (it * MS_TO_KMH).roundToInt() },
            headingDegrees = trueTrack,
            verticalSpeedMps = verticalRate,
            onGround = onGround,
            observedAt = Instant.ofEpochSecond(timePos)
        )
    }

    private fun fetchTrack(flight: HistoricalFlightRecord): List<TrackPointSnapshot> {
        val midpoint = flight.firstSeen + (flight.lastSeen - flight.firstSeen) / 2L
        val payload = client.get { builder ->
            builder.path("/tracks/all")
                .queryParam("icao24", flight.icao24)
                .queryParam("time", midpoint)
                .build()
        } ?: return emptyList()
        if (textField(payload, "icao24")?.lowercase() != flight.icao24 ||
            normalizeCallsign(textField(payload, "callsign")) != flight.callsign
        ) return emptyList()
        val path = payload.path("path")
        if (!path.isArray) return emptyList()
        val byTimestamp = LinkedHashMap<Instant, TrackPointSnapshot>()
        for (waypoint in path) {
            if (!waypoint.isArray || waypoint.size() < 5) continue
            val epoch = longValue(waypoint[0]) ?: continue
            if (epoch !in flight.firstSeen..flight.lastSeen) continue
            val lat = doubleValue(waypoint[1]) ?: continue
            val lon = doubleValue(waypoint[2]) ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val alt = doubleValue(waypoint[3])?.roundToInt()
            val trackDeg = doubleValue(waypoint[4])?.takeIf { it in 0.0..360.0 }
            val timestamp = Instant.ofEpochSecond(epoch)
            byTimestamp[timestamp] = TrackPointSnapshot(
                recordedAt = timestamp,
                latitude = lat,
                longitude = lon,
                altitudeMeters = alt,
                groundSpeedKmh = null,
                headingDegrees = trackDeg,
                verticalSpeedMps = null
            )
        }
        return byTimestamp.values.sortedBy { it.recordedAt }
    }

    private fun getCachedIcao24(key: String): String? = synchronized(icaoCache) { icaoCache[key] }

    private fun cacheIcao24(key: String, icao24: String) = synchronized(icaoCache) {
        icaoCache[key] = icao24
    }

    private fun evictIcao24(key: String) = synchronized(icaoCache) {
        icaoCache.remove(key)
    }

    private fun normalizeCallsign(raw: String?): String? =
        raw?.trim()?.uppercase()?.replace(" ", "")?.takeIf(String::isNotBlank)

    private fun formatCoord(value: Double): String = "%.4f".format(java.util.Locale.ROOT, value)

    private fun textField(node: JsonNode, field: String): String? = textValue(node.path(field))

    private fun longField(node: JsonNode, field: String): Long? = longValue(node.path(field))

    private fun textValue(node: JsonNode?): String? =
        node?.takeIf { !it.isMissingNode && !it.isNull && it.isValueNode }?.asString()?.takeIf(String::isNotBlank)

    private fun doubleValue(node: JsonNode?): Double? {
        if (node == null || node.isMissingNode || node.isNull || !node.isValueNode) return null
        return if (node.isNumber) node.asDouble().takeIf(Double::isFinite)
        else node.asString()?.toDoubleOrNull()?.takeIf(Double::isFinite)
    }

    private fun longValue(node: JsonNode?): Long? {
        if (node == null || node.isMissingNode || node.isNull || !node.isValueNode) return null
        return if (node.isNumber) node.asLong()
        else node.asString()?.toLongOrNull()
    }

    private fun boolValue(node: JsonNode?): Boolean? =
        node?.takeIf { it.isBoolean }?.asBoolean()

    private data class HistoricalFlightRecord(
        val icao24: String,
        val callsign: String,
        val firstSeen: Long,
        val lastSeen: Long
    )

    private data class LiveStateVector(
        val icao24: String,
        val callsign: String,
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Int?,
        val groundSpeedKmh: Int?,
        val headingDegrees: Double?,
        val verticalSpeedMps: Double?,
        val onGround: Boolean?,
        val observedAt: Instant
    )

    companion object {
        const val PROVIDER_CODE = "OPENSKY"
        private const val MAX_CACHED_ICAO24 = 500
        private const val MS_TO_KMH = 3.6
        private const val BBOX_HALF_LAT = 6.0
        private const val BBOX_HALF_LON = 8.0
        private const val LIVE_PROXIMITY_KM = 350.0
        private val ICAO24 = Regex("[0-9a-f]{6}")
        private val HISTORICAL_TOLERANCE = Duration.ofHours(1)
        private val LIVE_PRE_DEPARTURE = Duration.ofMinutes(15)
        private val LIVE_POST_ARRIVAL = Duration.ofMinutes(45)
        private val LIVE_FRESHNESS = Duration.ofMinutes(5)
    }
}
