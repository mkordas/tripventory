package io.tripventory.aviation.infrastructure.opensky

import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightObservation
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.TrackPointSnapshot
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Free non-commercial live and historical flight tracking provider backed by OpenSky Network REST API.
 * - Live active flights use `/states/all` (targeted by cached `icao24` or estimated bounding box).
 * - First live sighting opportunistically fetches `/tracks/all?time=0`.
 * - Completed/historical flights resolve `icao24` via `/flights/departure` (fallback `/flights/arrival`)
 *   and fetch `/tracks/all?time={midEpochSec}`. Missing ground speed in tracks is left `null`.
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
        val isHistorical = context.flightStatus in HISTORICAL_STATUSES || !now.isBefore(context.scheduledArrivalAt)
        return if (isHistorical) {
            fetchHistorical(context, candidates)
        } else {
            fetchLive(context, candidates, now)
        }
    }

    private fun fetchHistorical(
        context: LiveFlightLookupContext,
        candidates: Set<String>
    ): LiveFlightObservation? {
        val matched = resolveHistoricalFlight(context, candidates) ?: return null
        val midEpoch = matched.firstSeen + (matched.lastSeen - matched.firstSeen) / 2L
        cacheIcao24(context.key.cacheKey(), matched.icao24)
        val trackPoints = fetchTrack(matched.icao24, midEpoch)
        val lastPoint = trackPoints.lastOrNull()
        val status = if (context.flightStatus == "DIVERTED") "DIVERTED" else "ARRIVED"
        return LiveFlightObservation(
            providerCode = PROVIDER_CODE,
            operationalStatus = status,
            latitude = lastPoint?.latitude,
            longitude = lastPoint?.longitude,
            altitudeMeters = lastPoint?.altitudeMeters,
            groundSpeedKmh = null,
            headingDegrees = lastPoint?.headingDegrees,
            verticalSpeedMps = null,
            observedAt = lastPoint?.recordedAt ?: Instant.ofEpochSecond(matched.lastSeen),
            runwayDepartureAt = Instant.ofEpochSecond(matched.firstSeen),
            runwayArrivalAt = Instant.ofEpochSecond(matched.lastSeen),
            historicalTrack = trackPoints
        )
    }

    private fun resolveHistoricalFlight(
        context: LiveFlightLookupContext,
        candidates: Set<String>
    ): HistoricalFlightRecord? {
        val originIcao = context.origin?.icaoCode
        val destIcao = context.destination?.icaoCode
        if (originIcao != null) {
            val begin = context.scheduledDepartureAt.minus(WINDOW_BEFORE).epochSecond
            val end = context.scheduledDepartureAt.plus(WINDOW_AFTER).epochSecond
            val node = client.get { builder ->
                builder.path("/flights/departure")
                    .queryParam("airport", originIcao)
                    .queryParam("begin", begin)
                    .queryParam("end", end)
                    .build()
            }
            matchHistoricalRecord(node, candidates, originIcao, destIcao, context.scheduledDepartureAt)
                ?.let { return it }
        }
        if (destIcao != null) {
            val begin = context.scheduledArrivalAt.minus(WINDOW_BEFORE).epochSecond
            val end = context.scheduledArrivalAt.plus(WINDOW_AFTER).epochSecond
            val node = client.get { builder ->
                builder.path("/flights/arrival")
                    .queryParam("airport", destIcao)
                    .queryParam("begin", begin)
                    .queryParam("end", end)
                    .build()
            }
            matchHistoricalRecord(node, candidates, originIcao, destIcao, context.scheduledDepartureAt)
                ?.let { return it }
        }
        return null
    }

    private fun matchHistoricalRecord(
        payload: JsonNode?,
        candidates: Set<String>,
        originIcao: String?,
        destIcao: String?,
        scheduledDepartureAt: Instant
    ): HistoricalFlightRecord? {
        if (payload == null || !payload.isArray) return null
        val records = ArrayList<HistoricalFlightRecord>()
        for (entry in payload) {
            val icao24 = textField(entry, "icao24")?.lowercase() ?: continue
            val firstSeen = longField(entry, "firstSeen") ?: continue
            val lastSeen = longField(entry, "lastSeen") ?: continue
            if (lastSeen < firstSeen) continue
            records.add(
                HistoricalFlightRecord(
                    icao24 = icao24,
                    callsign = normalizeCallsign(textField(entry, "callsign")),
                    firstSeen = firstSeen,
                    lastSeen = lastSeen,
                    estDepartureAirport = textField(entry, "estDepartureAirport")?.uppercase(),
                    estArrivalAirport = textField(entry, "estArrivalAirport")?.uppercase()
                )
            )
        }
        if (records.isEmpty()) return null

        val depEpoch = scheduledDepartureAt.epochSecond
        val callsignMatches = records.filter { it.callsign != null && it.callsign in candidates }
        if (callsignMatches.isNotEmpty()) {
            return callsignMatches.minWithOrNull(
                compareBy(
                    { record ->
                        when {
                            originIcao != null && destIcao != null &&
                                record.estDepartureAirport == originIcao && record.estArrivalAirport == destIcao -> 0
                            originIcao != null && record.estDepartureAirport == originIcao -> 1
                            destIcao != null && record.estArrivalAirport == destIcao -> 1
                            else -> 2
                        }
                    },
                    { record -> abs(record.firstSeen - depEpoch) }
                )
            )
        }

        // Route-only fallback only when both airports match and the leg is unique in the window.
        if (originIcao != null && destIcao != null) {
            val routeMatches = records.filter {
                it.estDepartureAirport == originIcao &&
                    it.estArrivalAirport == destIcao &&
                    abs(it.firstSeen - depEpoch) <= ROUTE_FALLBACK_TOLERANCE_SECONDS
            }
            if (routeMatches.size == 1) return routeMatches.single()
        }
        return null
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
            val found = findStateByIcao24(payload, cachedIcao24)
            if (found == null) {
                evictIcao24(cacheKey)
            }
            found
        } else {
            findLiveStateInBoundingBox(context, candidates, now)
        } ?: return null

        val isFirstSighting = cachedIcao24 == null
        cacheIcao24(cacheKey, matched.icao24)
        val track = if (isFirstSighting) {
            try {
                fetchTrack(matched.icao24, 0L)
            } catch (_: ServiceUnavailableException) {
                emptyList()
            }
        } else {
            emptyList()
        }
        return LiveFlightObservation(
            providerCode = PROVIDER_CODE,
            operationalStatus = if (matched.onGround) "LANDED" else "ENROUTE",
            latitude = matched.latitude,
            longitude = matched.longitude,
            altitudeMeters = matched.altitudeMeters,
            groundSpeedKmh = matched.groundSpeedKmh,
            headingDegrees = matched.headingDegrees,
            verticalSpeedMps = matched.verticalSpeedMps,
            observedAt = matched.observedAt,
            historicalTrack = track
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

        for ((loMin, loMax) in longitudeBoxes(estimated.longitude)) {
            val payload = client.get { builder ->
                builder.path("/states/all")
                    .queryParam("lamin", formatCoord(laMin))
                    .queryParam("lomin", formatCoord(loMin))
                    .queryParam("lamax", formatCoord(laMax))
                    .queryParam("lomax", formatCoord(loMax))
                    .build()
            }
            findStateByCallsign(payload, candidates)?.let { return it }
        }
        return null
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

    private fun findStateByIcao24(payload: JsonNode?, icao24: String): LiveStateVector? {
        val states = payload?.path("states") ?: return null
        if (!states.isArray) return null
        for (state in states) {
            val parsed = parseStateVector(state) ?: continue
            if (parsed.icao24 == icao24) return parsed
        }
        return null
    }

    private fun findStateByCallsign(payload: JsonNode?, candidates: Set<String>): LiveStateVector? {
        val states = payload?.path("states") ?: return null
        if (!states.isArray) return null
        for (state in states) {
            val parsed = parseStateVector(state) ?: continue
            if (parsed.callsign != null && parsed.callsign in candidates) return parsed
        }
        return null
    }

    private fun parseStateVector(state: JsonNode): LiveStateVector? {
        if (!state.isArray || state.size() < 12) return null
        val icao24 = textValue(state[0])?.lowercase() ?: return null
        val callsign = normalizeCallsign(textValue(state[1]))
        val timePos = longValue(state[3])
        val lastContact = longValue(state[4])
        val lon = doubleValue(state[5]) ?: return null
        val lat = doubleValue(state[6]) ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val baroAlt = doubleValue(state[7])
        val onGround = boolValue(state[8])
        val velocityMps = doubleValue(state[9])
        val trueTrack = doubleValue(state[10])?.takeIf { it in 0.0..360.0 }
        val verticalRate = doubleValue(state[11])
        val geoAlt = if (state.size() > 13) doubleValue(state[13]) else null
        val observedEpoch = timePos ?: lastContact ?: return null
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
            observedAt = Instant.ofEpochSecond(observedEpoch)
        )
    }

    private fun fetchTrack(icao24: String, timeEpochSeconds: Long): List<TrackPointSnapshot> {
        val payload = client.get { builder ->
            builder.path("/tracks/all")
                .queryParam("icao24", icao24)
                .queryParam("time", timeEpochSeconds)
                .build()
        } ?: return emptyList()
        val path = payload.path("path")
        if (!path.isArray) return emptyList()
        val byTimestamp = LinkedHashMap<Instant, TrackPointSnapshot>()
        for (waypoint in path) {
            if (!waypoint.isArray || waypoint.size() < 5) continue
            val epoch = longValue(waypoint[0]) ?: continue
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

    private fun boolValue(node: JsonNode?): Boolean =
        node != null && !node.isMissingNode && !node.isNull && node.isBoolean && node.asBoolean()

    private data class HistoricalFlightRecord(
        val icao24: String,
        val callsign: String?,
        val firstSeen: Long,
        val lastSeen: Long,
        val estDepartureAirport: String?,
        val estArrivalAirport: String?
    )

    private data class LiveStateVector(
        val icao24: String,
        val callsign: String?,
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Int?,
        val groundSpeedKmh: Int?,
        val headingDegrees: Double?,
        val verticalSpeedMps: Double?,
        val onGround: Boolean,
        val observedAt: Instant
    )

    companion object {
        const val PROVIDER_CODE = "OPENSKY"
        private const val MAX_CACHED_ICAO24 = 500
        private const val MS_TO_KMH = 3.6
        private const val BBOX_HALF_LAT = 6.0
        private const val BBOX_HALF_LON = 8.0
        private const val ROUTE_FALLBACK_TOLERANCE_SECONDS = 14_400L
        private val WINDOW_BEFORE: Duration = Duration.ofHours(2)
        private val WINDOW_AFTER: Duration = Duration.ofHours(4)
        private val HISTORICAL_STATUSES = setOf("COMPLETED", "DIVERTED")
    }
}
