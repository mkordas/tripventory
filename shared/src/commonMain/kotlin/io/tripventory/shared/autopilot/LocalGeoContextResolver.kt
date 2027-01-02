package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class FerryPortNode(
    val portId: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = 600.0,
    val pairedPortIds: List<String> = emptyList()
)

@Serializable
data class WaterCorridor(
    val corridorId: String,
    val startPortId: String,
    val endPortId: String,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val isBridgeOrTunnel: Boolean = false
) {
    fun contains(lat: Double, lon: Double): Boolean =
        lat in minLat..maxLat && lon in minLon..maxLon
}

@Serializable
data class RoadBridgeTunnelCorridor(
    val corridorId: String,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    val halfWidthMeters: Double = 180.0,
    val isBridgeOrTunnel: Boolean = true
)

@Serializable
data class AirportGeoRef(
    val iata: String,
    val latitude: Double,
    val longitude: Double
)

@Serializable
data class PlaceGeoRef(
    val placeId: String,
    val latitude: Double,
    val longitude: Double,
    val isProtectedPark: Boolean = false
)

@Serializable
data class ActiveFlightGeoWindow(
    val flightId: String,
    val departureEpochMillis: Long,
    val arrivalEpochMillis: Long,
    val originIata: String? = null,
    val destinationIata: String? = null
)

/**
 * Deterministic offline resolver producing [GeoContextHint] from raw coordinates alone.
 *
 * Uses local first-party catalogues (airports, places, ferry port pairs, water corridors,
 * negative bridge/tunnel/coastal-road corridors) and optional matched flight windows.
 * Never performs network lookups or relies on pre-labeled hints.
 */
class LocalGeoContextResolver(
    private val ferryPorts: List<FerryPortNode> = DEFAULT_FERRY_PORTS,
    private val waterCorridors: List<WaterCorridor> = DEFAULT_WATER_CORRIDORS,
    private val roadCorridors: List<RoadBridgeTunnelCorridor> = DEFAULT_ROAD_BRIDGE_CORRIDORS,
    private val airports: List<AirportGeoRef> = emptyList(),
    private val places: List<PlaceGeoRef> = emptyList(),
    private val activeFlights: List<ActiveFlightGeoWindow> = emptyList(),
    private val cableCarCorridors: List<RoadBridgeTunnelCorridor> = emptyList(),
    private val skiSlopes: List<RoadBridgeTunnelCorridor> = emptyList()
) {
    private var lastVisitedPortId: String? = null
    private val portIndex = SpatialCorridorIndex(ferryPorts) { p ->
        val pad = (p.radiusMeters / 111_000.0) + 0.01
        SpatialCorridorIndex.CorridorBounds(p.latitude - pad, p.latitude + pad, p.longitude - pad, p.longitude + pad)
    }
    private val waterIndex = SpatialCorridorIndex(waterCorridors) { w ->
        SpatialCorridorIndex.CorridorBounds(w.minLat, w.maxLat, w.minLon, w.maxLon)
    }
    private val roadIndex = SpatialCorridorIndex(roadCorridors) { r ->
        val pad = (r.halfWidthMeters / 111_000.0) + 0.01
        SpatialCorridorIndex.CorridorBounds(
            min(r.startLat, r.endLat) - pad, max(r.startLat, r.endLat) + pad,
            min(r.startLon, r.endLon) - pad, max(r.startLon, r.endLon) + pad
        )
    }
    private val cableIndex = SpatialCorridorIndex(cableCarCorridors) { c ->
        val pad = (c.halfWidthMeters / 111_000.0) + 0.01
        SpatialCorridorIndex.CorridorBounds(
            min(c.startLat, c.endLat) - pad, max(c.startLat, c.endLat) + pad,
            min(c.startLon, c.endLon) - pad, max(c.startLon, c.endLon) + pad
        )
    }
    private val skiIndex = SpatialCorridorIndex(skiSlopes) { c ->
        val pad = (c.halfWidthMeters / 111_000.0) + 0.01
        SpatialCorridorIndex.CorridorBounds(
            min(c.startLat, c.endLat) - pad, max(c.startLat, c.endLat) + pad,
            min(c.startLon, c.endLon) - pad, max(c.startLon, c.endLon) + pad
        )
    }

    fun reset() {
        lastVisitedPortId = null
    }

    fun resolve(sample: AutopilotSample, history: List<AutopilotSample> = emptyList()): GeoContextHint {
        val lat = sample.latitude
        val lon = sample.longitude
        if (!lat.isFinite() || !lon.isFinite() || (lat == 0.0 && lon == 0.0)) {
            return GeoContextHint()
        }

        // Airport proximity
        var nearestAirport: AirportGeoRef? = null
        var nearestAirportDist = Double.POSITIVE_INFINITY
        for (airport in airports) {
            val d = AutopilotGeo.distanceMeters(lat, lon, airport.latitude, airport.longitude)
            if (d < nearestAirportDist) {
                nearestAirportDist = d
                nearestAirport = airport
            }
        }
        val airportIata = if (nearestAirport != null && nearestAirportDist <= AIRPORT_RADIUS_M) nearestAirport.iata else null

        // Place / park proximity
        var nearestPlaceDist = Double.POSITIVE_INFINITY
        var inProtectedPark = false
        for (place in places) {
            val d = AutopilotGeo.distanceMeters(lat, lon, place.latitude, place.longitude)
            if (d < nearestPlaceDist) nearestPlaceDist = d
            if (place.isProtectedPark && d <= PARK_RADIUS_M) inProtectedPark = true
        }

        // Ferry port proximity & paired-port tracking via spatial grid index
        var nearPort: FerryPortNode? = null
        var nearPortDist = Double.POSITIVE_INFINITY
        for (port in portIndex.candidatesAt(lat, lon)) {
            val d = AutopilotGeo.distanceMeters(lat, lon, port.latitude, port.longitude)
            if (d <= port.radiusMeters && d < nearPortDist) {
                nearPortDist = d
                nearPort = port
            }
        }
        if (nearPort != null) {
            lastVisitedPortId = nearPort.portId
        }
        val inferredPairedPort = if (nearPort != null && nearPort.pairedPortIds.isNotEmpty()) {
            nearPort.pairedPortIds.first()
        } else {
            history.asReversed().firstNotNullOfOrNull { prev ->
                portIndex.candidatesAt(prev.latitude, prev.longitude).firstOrNull { port ->
                    AutopilotGeo.distanceMeters(prev.latitude, prev.longitude, port.latitude, port.longitude) <= port.radiusMeters
                }?.portId
            }?.let { startId ->
                ferryPorts.firstOrNull { it.portId == startId }?.pairedPortIds?.firstOrNull()
            } ?: lastVisitedPortId?.let { startId ->
                ferryPorts.firstOrNull { it.portId == startId }?.pairedPortIds?.firstOrNull()
            }
        }

        // Negative corridors: bridges, tunnels, coastal roads beat water classification.
        val matchingRoad = roadIndex.candidatesAt(lat, lon).firstOrNull { corridor ->
            distanceToSegmentMeters(lat, lon, corridor.startLat, corridor.startLon, corridor.endLat, corridor.endLon) <= corridor.halfWidthMeters
        }
        val onBridgeOrTunnel = matchingRoad?.isBridgeOrTunnel == true
        val onRoadCorridor = matchingRoad != null

        // Water corridor check (only positive if not explicitly on a bridge/tunnel corridor).
        val matchingWater = waterIndex.candidatesAt(lat, lon).firstOrNull { it.contains(lat, lon) }
        val onWaterSurface = matchingWater != null && !matchingWater.isBridgeOrTunnel && !onBridgeOrTunnel
        val pairedDest = inferredPairedPort ?: matchingWater?.endPortId

        // Tracked flight window overlap
        val flightMatch = activeFlights.singleOrNull { win ->
            sample.epochMillis in (win.departureEpochMillis - FLIGHT_BUFFER_MS)..(win.arrivalEpochMillis + FLIGHT_BUFFER_MS)
        }

        val onCableCar = cableIndex.candidatesAt(lat, lon).any { c ->
            distanceToSegmentMeters(lat, lon, c.startLat, c.startLon, c.endLat, c.endLon) <= c.halfWidthMeters
        }
        val onSki = skiIndex.candidatesAt(lat, lon).any { c ->
            distanceToSegmentMeters(lat, lon, c.startLat, c.startLon, c.endLat, c.endLon) <= c.halfWidthMeters
        }

        return GeoContextHint(
            nearAirportIata = airportIata,
            distanceToAirportM = nearestAirportDist.takeIf { it.isFinite() && it <= AIRPORT_RADIUS_M },
            nearFerryPortId = nearPort?.portId,
            distanceToFerryPortM = nearPortDist.takeIf { it.isFinite() && nearPort != null },
            pairedFerryDestinationPortId = if (onWaterSurface || nearPort != null) pairedDest else null,
            onRoadCorridor = onRoadCorridor,
            onWaterSurface = onWaterSurface,
            onBridgeOrTunnel = onBridgeOrTunnel || matchingWater?.isBridgeOrTunnel == true,
            onCableCarCorridor = onCableCar,
            onSkiSlope = onSki,
            nearPoiDistanceM = nearestPlaceDist.takeIf { it.isFinite() && it <= POI_RADIUS_M },
            activeFlightMatchId = flightMatch?.flightId,
            inProtectedSafariPark = inProtectedPark
        )
    }

    /** Equirectangular perpendicular point-to-segment distance in meters (accurate over corridor scales). */
    private fun distanceToSegmentMeters(
        lat: Double,
        lon: Double,
        aLat: Double,
        aLon: Double,
        bLat: Double,
        bLon: Double
    ): Double {
        val refLatRad = ((aLat + bLat) * 0.5) * (kotlin.math.PI / 180.0)
        val cosLat = cos(refLatRad).coerceAtLeast(0.01)
        val mPerDegLat = 111_320.0
        val mPerDegLon = 111_320.0 * cosLat
        val px = (lon - aLon) * mPerDegLon
        val py = (lat - aLat) * mPerDegLat
        val bx = (bLon - aLon) * mPerDegLon
        val by = (bLat - aLat) * mPerDegLat
        val segLenSq = bx * bx + by * by
        if (segLenSq < 1e-6) return sqrt(px * px + py * py)
        val t = max(0.0, min(1.0, (px * bx + py * by) / segLenSq))
        val dx = px - t * bx
        val dy = py - t * by
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        private const val AIRPORT_RADIUS_M = 4_000.0
        private const val POI_RADIUS_M = 500.0
        private const val PARK_RADIUS_M = 8_000.0
        private const val FLIGHT_BUFFER_MS = 15L * 60_000L

        /**
         * First-party offline ferry port pairs and water crossings (Lake Garda, Channel, Baltic,
         * Messina, etc.) alongside explicit negative bridge/tunnel corridors so raw coordinates
         * distinguish ferries from coastal roads, bridges, and tunnels without network lookups.
         */
        val DEFAULT_FERRY_PORTS: List<FerryPortNode> = listOf(
            // Exact G03 passenger ferry (Malcesine–Limone)
            FerryPortNode("IT-GARDA-MALCESINE", 45.7647, 10.8085, 650.0, listOf("IT-GARDA-LIMONE")),
            FerryPortNode("IT-GARDA-LIMONE", 45.8142, 10.7938, 650.0, listOf("IT-GARDA-MALCESINE")),
            // Real car ferry (Torri del Benaco–Toscolano Maderno)
            FerryPortNode("IT-GARDA-TORRI", 45.6095, 10.6865, 650.0, listOf("IT-GARDA-TOSCOLANO")),
            FerryPortNode("IT-GARDA-TOSCOLANO", 45.6378, 10.6130, 650.0, listOf("IT-GARDA-TORRI")),
            FerryPortNode("GB-DOVER", 51.1260, 1.3340, 1_200.0, listOf("FR-CALAIS")),
            FerryPortNode("FR-CALAIS", 50.9660, 1.8680, 1_200.0, listOf("GB-DOVER")),
            FerryPortNode("PL-GDYNIA", 54.5340, 18.5450, 1_000.0, listOf("SE-KARLSKRONA")),
            FerryPortNode("SE-KARLSKRONA", 56.1600, 15.5880, 1_000.0, listOf("PL-GDYNIA")),
            FerryPortNode("IT-VILLA-SG", 38.2190, 15.6340, 800.0, listOf("IT-MESSINA")),
            FerryPortNode("IT-MESSINA", 38.1940, 15.5570, 800.0, listOf("IT-VILLA-SG"))
        )

        val DEFAULT_WATER_CORRIDORS: List<WaterCorridor> = listOf(
            WaterCorridor("GARDA-MALCESINE-LIMONE", "IT-GARDA-MALCESINE", "IT-GARDA-LIMONE", 45.758, 45.822, 10.785, 10.818),
            WaterCorridor("GARDA-CROSSING", "IT-GARDA-TORRI", "IT-GARDA-TOSCOLANO", 45.595, 45.650, 10.600, 10.700),
            WaterCorridor("DOVER-CALAIS", "GB-DOVER", "FR-CALAIS", 50.94, 51.15, 1.30, 1.92),
            WaterCorridor("GDYNIA-KARLSKRONA", "PL-GDYNIA", "SE-KARLSKRONA", 54.52, 56.18, 15.55, 18.60),
            WaterCorridor("MESSINA-STRAIT", "IT-VILLA-SG", "IT-MESSINA", 38.18, 38.24, 15.54, 15.65)
        )

        val DEFAULT_ROAD_BRIDGE_CORRIDORS: List<RoadBridgeTunnelCorridor> = listOf(
            // Oresund Bridge negative corridor so highway over water never triggers ferry mode
            RoadBridgeTunnelCorridor("ORESUND-BRIDGE", 55.6050, 12.6600, 55.5650, 12.9050, 220.0, true),
            // Storebaelt Bridge
            RoadBridgeTunnelCorridor("STOREBAELT-BRIDGE", 55.3440, 10.8920, 55.3400, 11.1250, 220.0, true),
            // Channel Tunnel (rail/shuttle tunnel under water)
            RoadBridgeTunnelCorridor("CHANNEL-TUNNEL", 51.0970, 1.1550, 50.9280, 1.8080, 500.0, true),
            // Lake Garda coastal Gardesana Orientale road
            RoadBridgeTunnelCorridor("GARDESANA-EAST", 45.5700, 10.7130, 45.7750, 10.8160, 120.0, false)
        )

        fun buildWith(
            airports: List<AirportGeoRef>,
            places: List<PlaceGeoRef>,
            activeFlights: List<ActiveFlightGeoWindow> = emptyList()
        ): LocalGeoContextResolver = LocalGeoContextResolver(
            airports = airports,
            places = places,
            activeFlights = activeFlights
        )
    }
}
