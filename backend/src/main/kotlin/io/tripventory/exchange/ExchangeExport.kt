package io.tripventory.exchange

import io.tripventory.archive.infrastructure.jdbc.JdbcPersonalArchiveRepository
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.shared.api.*
import io.tripventory.story.application.JourneyService
import kotlinx.serialization.json.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.Base64
import java.util.UUID

@Service
class ExchangeExport(
    private val archive: JdbcPersonalArchiveRepository,
    private val journeys: JourneyService,
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
    private val historicalAirports: HistoricalAirportResolver
) {
    @Transactional(readOnly = true)
    fun export(user: UUID, format: String): ExchangeFile {
        val history = journeys.list(user)
        val members = history.flatMap { it.members }.map { it.activityId }.toSet()
        val airportCodes = jdbc.query(
            """SELECT DISTINCT a.geo_entity_id, a.source_ident
               FROM airport_detail a JOIN flight_activity f
               ON a.geo_entity_id IN (f.origin_airport_id,f.destination_airport_id,f.actual_destination_airport_id) WHERE f.user_id = ?""",
            { rs,_ -> rs.getString(1) to rs.getString(2) },user
        ).toMap()
        val exportsFlights = format in setOf("tvx","zip","openflights","flightmemory")
        val vendorFlights = format in setOf("openflights","flightmemory")
        val flights = if (!exportsFlights) emptyMap() else archive.loadFlights(user)
            .filter { it.deletedAt == null && it.activityStatus != "SOFT_DELETED" &&
                it.flightStatus in setOf("COMPLETED","DIVERTED") }
            .map { flight ->
                if (!exportsFlights) flight else {
                    val actualId = flight.actualDestinationAirportId
                    require(!vendorFlights || flight.flightStatus != "DIVERTED" || actualId != null) {
                        "This flight log format cannot represent an unknown actual diversion. Export TVX instead."
                    }
                    val actualCode = actualId?.let {
                        exportAirportCode(flight,it,flight.actualDestinationAirportIata,airportCodes[it],false,format,actual=true)
                    }
                    flight.copy(
                        originAirportIata = exportAirportCode(flight,flight.originAirportId,flight.originAirportIata,
                            airportCodes[flight.originAirportId],true,format),
                        destinationAirportIata = exportAirportCode(flight,flight.destinationAirportId,flight.destinationAirportIata,
                            airportCodes[flight.destinationAirportId],false,format),
                        actualDestinationAirportIata = actualCode
                    )
                }
            }.associateBy { it.activityId }
        val visits = archive.loadVisits(user)
            .filter { it.deletedAt == null && it.activityStatus != "SOFT_DELETED" && it.source != "DERIVED_PROPAGATION" }
            .associateBy { it.activityId }
        val roads = archive.loadRoadTrips(user)
            .filter { it.deletedAt == null && it.activityStatus != "SOFT_DELETED" && it.activityStatus == "COMPLETED" && it.tripStatus == "COMPLETED" }
        val timing = jdbc.query(
            "SELECT id,order_mode,date_precision,date_semantics FROM road_trip_entry WHERE user_id = ?",
            { rs,_ -> rs.getString(1) to Triple(rs.getString(2),rs.getString(3),rs.getString(4)) }, user
        ).toMap()
        val trips = history.map { j ->
            val places = j.members.filter { it.memberKind == "VISIT" }.map { m ->
                StoryVisitDraftDto(m.memberId,m.displayName,geoEntityId = m.geoEntityId, entityType = m.entityType,
                    countryCode = m.countryCode, time = m.time, notes = m.notes, orderRank = m.orderRank.takeUnless { j.orderMode == "UNORDERED" },
                    latitude = m.latitude,longitude = m.longitude, groupLabel = m.groupLabel,
                    countrySideIds = visits[m.activityId]?.countryScopeIds.orEmpty())
            }
            val air = j.members.mapNotNull { m -> flights[m.activityId]?.draft(m.memberId) }
            val keys = (places.map { it.clientKey } + air.map { it.clientKey } + j.legs.map { it.clientKey }).toSet()
            val completeRanks = places.mapNotNull { it.orderRank }.distinct().size == places.size
            val order = if (j.orderMode == "ORDERED" && places.size > 1 && !completeRanks) "PARTIAL" else j.orderMode
            StoryJourneyDraftDto(j.id,j.title,j.time,order,originLabel = j.originLabel,returnLabel = j.returnLabel,
                notes = j.notes,visits = places,legs = j.legs,flights = air,
                orderEdges = if (format in setOf("tvx","zip")) projectPortableOrder(j.orderEdges, keys) else emptyList())
        }.toMutableList()
        roads.forEach { r ->
            val (mode,precision,semantics) = timing.getValue(r.tripId)
            val ordered = mode == "ORDERED"
            val time = if (r.startsOn == null) StoryTimeDto() else StoryTimeDto(
                if (precision == "EXACT_DAY" && r.startsOn != r.endsOn && r.endsOn != null) "DATE_RANGE" else precision,
                semantics,r.startsOn,r.endsOn ?: r.startsOn)
            val stops = r.stops.filterNot { it.isTransit }.sortedBy { it.ordinal }.map { s ->
                StoryVisitDraftDto(s.stopId,s.cityName ?: s.cityGeoEntityId,geoEntityId = s.cityGeoEntityId,
                    entityType = "CITY",time = date(s.arrivalOn),orderRank = s.ordinal.takeIf { ordered },notes = s.note)
            }
            if (stops.isNotEmpty()) trips += StoryJourneyDraftDto(r.tripId,r.title,time = time,orderMode = mode,
                visits = stops,notes = r.notes, legs = listOf(StoryLegDraftDto(r.tripId,r.travelMode)),
                orderEdges = if (ordered) stops.zipWithNext { a,b -> StoryOrderEdgeDto(a.clientKey,b.clientKey) } else emptyList())
        }
        val standaloneVisits = visits.values.filter { it.activityId !in members && it.source != "ROAD_TRIP_CONFIRMATION" }
        val standaloneIds = standaloneVisits.map { UUID.fromString(it.visitId) }
        val standaloneMeta = if (standaloneIds.isEmpty()) emptyMap() else jdbc.query(
            """SELECT v.id, v.time_meta::text AS time_meta
                 FROM visit_episode v
                WHERE v.user_id = ? AND v.id = ANY(?::uuid[])""",
            { rs, _ -> rs.getString("id") to rs.getString("time_meta") },
            user, standaloneIds.toTypedArray()
        ).toMap()
        val otherVisits = standaloneVisits.map {
            val rawMeta = standaloneMeta[it.visitId]
            val meta = rawMeta?.let { json -> runCatching { objectMapper.readTree(json) }.getOrNull() }
            val time = StoryTimeDto(
                precision = it.datePrecision,
                semantics = it.dateSemantics ?: "UNSPECIFIED",
                startsOn = it.startsOn,
                endsOn = it.endsOn,
                season = meta?.path("season")?.takeIf { n -> n.isString }?.asString(),
                hemisphere = meta?.path("hemisphere")?.takeIf { n -> n.isString }?.asString(),
                decade = meta?.path("decade")?.takeIf { n -> n.isNumber }?.asInt(),
                ageYears = meta?.path("ageYears")?.takeIf { n -> n.isNumber }?.asInt(),
                openEndDirection = meta?.path("openEndDirection")?.takeIf { n -> n.isString }?.asString(),
                rawExpression = meta?.path("rawExpression")?.takeIf { n -> n.isString }?.asString(),
                resolutionNote = meta?.path("resolutionNote")?.takeIf { n -> n.isString }?.asString(),
                approximate = meta?.path("approximate")?.asBoolean(false) ?: false,
                inheritedFromJourney = meta?.path("inheritedFromJourney")?.asBoolean(false) ?: false
            )
            StoryVisitDraftDto(it.visitId,it.entityName ?: it.geoEntityId,geoEntityId = it.geoEntityId,entityType = it.entityType,
                notes = it.notes,countrySideIds = it.countryScopeIds, time = time)
        }
        // Keep independent records separate, without implying a shared itinerary.
        otherVisits.forEach { trips += StoryJourneyDraftDto("standalone-"+it.clientKey,it.rawMention,visits = listOf(it)) }
        flights.values.filter { it.activityId !in members }.forEach {
            trips += StoryJourneyDraftDto("standalone-"+it.activityId,"${it.originAirportIata} – ${it.destinationAirportIata}",
                flights = listOf(it.draft(it.activityId)))
        }
        val missing = trips.flatMap { it.visits }.filter { it.latitude == null }.mapNotNull { it.geoEntityId }.distinct()
        val coords = if (missing.isEmpty()) emptyMap() else jdbc.query(
            """SELECT geo_entity_id, ST_Y(ST_PointOnSurface(geom)), ST_X(ST_PointOnSurface(geom))
                FROM geo_entity_geometry WHERE geometry_role = 'PRIMARY' AND geo_entity_id = ANY(?::uuid[])""",
            { rs,_ -> rs.getString(1) to (rs.getDouble(2) to rs.getDouble(3)) }, missing.map(UUID::fromString).toTypedArray()
        ).toMap()
        val endpointIds = if (format == "tvx") trips.flatMap { trip ->
            trip.legs.flatMap { listOfNotNull(it.originGeoEntityId, it.destinationGeoEntityId) }
        }.distinct() else emptyList()
        val placeIds = (trips.flatMap { it.visits }.mapNotNull { it.geoEntityId } + endpointIds).distinct()
        val countryHints = if (placeIds.isEmpty()) emptyMap() else jdbc.query(
            """WITH RECURSIVE ancestors(place_id,id,depth) AS (
                   SELECT id,id,0 FROM geo_entity WHERE id=ANY(?::uuid[])
                   UNION
                   SELECT a.place_id,r.parent_geo_entity_id,a.depth+1 FROM ancestors a
                     JOIN geo_entity_relationship r ON r.child_geo_entity_id=a.id WHERE a.depth<4)
               SELECT DISTINCT a.place_id,t.geo_entity_id,COALESCE(NULLIF(trim(t.iso_3166_1_alpha2),''),
                   NULLIF(trim(t.iso_3166_1_alpha3),''))
                 FROM ancestors a JOIN territorial_unit_detail t ON t.geo_entity_id=a.id
                 JOIN geo_entity e ON e.id=t.geo_entity_id WHERE e.canonical_entity_id IS NULL""",
            { rs,_ -> Triple(rs.getString(1),rs.getString(2),rs.getString(3)) },placeIds.map(UUID::fromString).toTypedArray()
        ).groupBy { it.first }.mapValues { (_, rows) -> rows.singleOrNull()?.third }
        val sideIds = trips.flatMap { it.visits }.flatMap { it.countrySideIds }.distinct()
        val portablePlaces = format in setOf("tvx","zip","csv")
        val sideCodes = if (sideIds.isEmpty()) emptyMap() else jdbc.query(
            """SELECT t.geo_entity_id,COALESCE(NULLIF(trim(t.iso_3166_1_alpha2),''),NULLIF(trim(t.iso_3166_1_alpha3),''),
                   'MAP:' || upper(NULLIF(trim(t.map_key),'')))
               FROM territorial_unit_detail t JOIN geo_entity e ON e.id=t.geo_entity_id
               WHERE t.geo_entity_id=ANY(?::uuid[]) AND e.canonical_entity_id IS NULL""",
            { rs,_ -> rs.getString(1) to rs.getString(2)?.trim() },sideIds.map(UUID::fromString).toTypedArray()
        ).toMap()
        if (portablePlaces) sideCodes.forEach { (id, value) ->
            val code = requireNotNull(value) { "An explicit country side has no portable country code" }
            require(resolvePortableCountrySide(jdbc,code).toString() == id) { "Ambiguous portable country side" }
        }
        val records = trips.filter { it.visits.isNotEmpty() || it.flights.isNotEmpty() || it.legs.isNotEmpty() }.map { j ->
            j.copy(visits = j.visits.map { v ->
                val positioned = coords[v.geoEntityId]?.let { v.copy(latitude = it.first,longitude = it.second) } ?: v
                val countryHint = if (positioned.countrySideIds.isEmpty()) countryHints[positioned.geoEntityId]
                    else positioned.countrySideIds.singleOrNull()?.let { sideCodes[it] }?.takeUnless { it.startsWith("MAP:") }
                val codes = if (portablePlaces) positioned.countrySideIds.map { id ->
                    requireNotNull(sideCodes[id]) { "An explicit country side has no portable country code" }
                } else emptyList()
                positioned.copy(countrySideCodes = codes,countryCode = countryHint)
            })
        }
        val ids = placeIds
        val refs = if (format !in setOf("tvx","zip","csv") || ids.isEmpty()) emptyMap() else jdbc.query(
            """SELECT geo_entity_id,lower(source_code),external_id FROM geo_entity_external_id
               WHERE geo_entity_id = ANY(?::uuid[]) AND source_code IN ('GEONAMES','UNESCO_WHC','WIKIDATA','TRIPVENTORY_CURATED_SIGHT')
               ORDER BY geo_entity_id,source_code,external_id""",
            { rs,_ -> Triple(rs.getString(1),rs.getString(2),rs.getString(3)) },ids.map(UUID::fromString).toTypedArray()
        ).groupBy { it.first }.mapValues { (_, rows) -> rows.associate { it.second to it.third } }
        if (format != "tvx") return writeExchange(format, records, roads,
            refs.mapValues { it.value - "tripventory_curated_sight" }.filterValues { it.isNotEmpty() })
        val portable = refs.toMutableMap()
        val metadata = if (endpointIds.isEmpty()) emptyMap() else jdbc.query(
            """SELECT e.id,e.canonical_name,e.entity_type,a.source_ident
                 FROM geo_entity e LEFT JOIN airport_detail a ON a.geo_entity_id=e.id
                WHERE e.id=ANY(?::uuid[]) AND e.canonical_entity_id IS NULL""",
            { rs, _ ->
                val id = rs.getString(1)
                val ident = rs.getString(4)
                if (ident != null && ident.matches(Regex("[a-zA-Z0-9._-]{1,120}"))) {
                    portable[id] = mapOf("airport_ident" to ident)
                }
                id to EndpointMetadata(rs.getString(2), rs.getString(3), countryHints[id])
            }, endpointIds.map(UUID::fromString).toTypedArray()
        ).toMap()
        require(metadata.size == endpointIds.size) { "A journey endpoint is no longer canonical" }
        return writeExchange(format, records, roads, portable, metadata)
    }

    private fun exportAirportCode(
        flight: ArchiveFlightDto, id: String, iata: String?, stableIdent: String?,
        departure: Boolean, format: String, actual: Boolean = false,
    ): String {
        val coarse = flight.timePrecision in setOf("MONTH","YEAR")
        val rawStart = if (coarse) flight.departureSpanStart else if (departure)
            if (format in setOf("openflights","flightmemory")) flight.actualDepartureLocal?.substringBefore('T')
                ?: flight.scheduledDepartureDate ?: flight.scheduledDepartureLocal?.substringBefore('T')
            else flight.scheduledDepartureDate ?: flight.scheduledDepartureLocal?.substringBefore('T')
        else if (actual) flight.actualArrivalLocal?.substringBefore('T') ?: flight.scheduledArrivalDate
            ?: flight.scheduledArrivalLocal?.substringBefore('T')
        else flight.scheduledArrivalDate ?: flight.scheduledArrivalLocal?.substringBefore('T')
        val start = java.time.LocalDate.parse(requireNotNull(rawStart))
        val end = if (coarse) java.time.LocalDate.parse(requireNotNull(flight.departureSpanEnd)) else start
        fun resolve(code: String) = if (coarse) historicalAirports.resolveCoarse(code,start,end,"Export")
            else historicalAirports.resolve(code,start,"Export")
        val stable = stableIdent?.trim()?.takeIf { it.length != 3 }
        val code = stable ?: requireNotNull(iata?.trim()) { "A portable airport identifier is not available" }
        val resolved = resolve(code)
        require(resolved.airport.geoEntityId.toString() == id) { "Airport identity cannot be represented safely in this file format" }
        if (format in setOf("tvx","zip")) return code
        val vendorCode = resolved.iata
        require(resolve(vendorCode).airport.geoEntityId.toString() == id) { "Historical airport code is ambiguous in this format. Export TVX instead." }
        return vendorCode
    }

    internal fun flightDraft(flight: ArchiveFlightDto, key: String) = flight.draft(key)

    private fun ArchiveFlightDto.draft(key: String) = StoryFlightDraftDto(key,originIata = originAirportIata,
        destinationIata = destinationAirportIata,flightNumber = flightNumber,timePrecision = timePrecision,status = flightStatus,
        departureDate = scheduledDepartureDate ?: departureSpanStart ?: scheduledDepartureLocal?.take(10),
        arrivalDate = scheduledArrivalDate ?: scheduledArrivalLocal?.take(10),
        departureTime = scheduledDepartureLocal?.takeIf { 'T' in it }?.substringAfter('T')?.ifBlank { null },
        arrivalTime = scheduledArrivalLocal?.takeIf { 'T' in it }?.substringAfter('T')?.ifBlank { null },
        portableFlight = StoryPortableFlightFactsDto(
            scheduledDeparture = portableMoment(scheduledDepartureLocal,scheduledDepartureZone,scheduledDepartureOffset,scheduledDepartureAt),
            scheduledArrival = portableMoment(scheduledArrivalLocal,scheduledArrivalZone,scheduledArrivalOffset,scheduledArrivalAt),
            actualDeparture = portableMoment(actualDepartureLocal,actualDepartureZone,actualDepartureOffset,actualDepartureAt),
            actualArrival = portableMoment(actualArrivalLocal,actualArrivalZone,actualArrivalOffset,actualArrivalAt),
            actualDestinationCode = actualDestinationAirportIata,
            departureSpanStart = departureSpanStart, departureSpanEnd = departureSpanEnd,
            marketingCarrierCode = marketingCarrierCode, operatingCarrierCode = operatingCarrierCode
        ))

    private fun portableMoment(local: String?, zone: String?, offset: String?, instant: String?): StoryPortableFlightMomentDto? {
        // Old untimed archive rows may carry a date-only display string, but never a clock.
        if (zone == null && offset == null && instant == null && (local == null || 'T' !in local)) return null
        return StoryPortableFlightMomentDto(requireNotNull(local), requireNotNull(zone), requireNotNull(offset), requireNotNull(instant))
    }

}

private val invalidXmlControlChars = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")
internal fun sanitizeXml(value: String) = value.replace(invalidXmlControlChars, "").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
private fun xml(value: String) = sanitizeXml(value)

internal fun writeExchange(format: String, trips: List<StoryJourneyDraftDto>, roads: List<ArchiveRoadTripDto> = emptyList(),
                           externalIds: Map<String,ExternalIds> = emptyMap(),
                           metadata: Map<String, EndpointMetadata> = emptyMap()): ExchangeFile {
    val visits = trips.flatMap { it.visits }
    val points = visits.filter { it.latitude != null && it.longitude != null }
    fun file(ext: String, mime: String, bytes: ByteArray): ExchangeFile {
        require(bytes.size <= LIMIT)
        return ExchangeFile("past-trips.$ext",Base64.getEncoder().encodeToString(bytes),mime)
    }
    fun text(ext: String, mime: String, value: String) = file(ext,mime,value.toByteArray())
    require(trips.isNotEmpty() || format == "gpx" && roads.any { it.trackPoints.isNotEmpty() })
    if (format in setOf("tvx","zip")) {
        requireExchangeSize(trips)
        require(trips.all { it.orderEdges.size <= 10_000 }) { "Exported ordering exceeds 10,000 relations" }
        // The CSV reader bounds each entire table, including order_edges.csv, across journeys.
        require(format != "zip" || trips.sumOf { it.orderEdges.size.toLong() } <= 10_000) {
            "CSV ZIP ordering exceeds 10,000 relations; export TVX instead"
        }
    }
    return when (format) {
        "tvx" -> text("tvx.json","application/json",tvx(trips,externalIds,metadata))
        "csv" -> {
            // Count only records actually emitted by the visit-only format.
            val projected = trips.filter { it.visits.isNotEmpty() }.map {
                it.copy(legs = emptyList(), flights = emptyList(), orderEdges = emptyList())
            }
            requireExchangeSize(projected)
            require(projected.all { it.clientKey.isNotBlank() } &&
                projected.map { it.clientKey.trim() }.distinct().size == projected.size) {
                "Exported CSV journey identities must be unique"
            }
            require(projected.filter { it.clientKey.startsWith("standalone-") }.all {
                it.visits.size == 1 && it.visits.single().orderRank == null
            }) { "A standalone CSV record must contain one unordered visit" }
            text("csv","text/csv",visitsCsv(projected,externalIds,standaloneAsBlank = true))
        }
        "zip" -> {
            val files = tables(trips, externalIds)
            require(files.values.sumOf { it.toByteArray().size.toLong() } <= LIMIT) {
                "Uncompressed CSV tables exceed 8 MiB"
            }
            file("zip", "application/zip", pack(files))
        }
        "openflights","flightmemory" -> {
            val flown = trips.map { trip -> trip.copy(flights = trip.flights.map { f ->
                val facts = f.portableFlight
                require(f.status != "DIVERTED" || facts?.actualDestinationCode != null)
                f.copy(destinationIata = facts?.actualDestinationCode ?: f.destinationIata,
                    departureDate = facts?.actualDeparture?.localDateTime?.substringBefore('T') ?: f.departureDate)
            }) }
            text("$format.csv","text/csv",flightCsv(flown,format == "flightmemory"))
        }
        "ics" -> text("ics","text/calendar",calendar(visits))
        "geojson" -> {
            require(points.isNotEmpty())
            text("geojson","application/geo+json",buildJsonObject {
                put("type","FeatureCollection")
                putJsonArray("features") {
                    trips.forEach { j ->
                        j.visits.filter { it.latitude != null && it.longitude != null }.forEach { v ->
                            addJsonObject {
                                put("type","Feature")
                                putJsonObject("properties") {
                                    put("journey",j.title)
                                    put("name",v.rawMention)
                                    v.countryCode?.let { put("country",it) }
                                    v.time.label()?.let { put("date",it) }
                                }
                                putJsonObject("geometry") {
                                    put("type","Point")
                                    putJsonArray("coordinates") { add(v.longitude!!); add(v.latitude!!) }
                                }
                            }
                        }
                    }
                }
            }.toString())
        }
        "kml","kmz" -> {
            require(points.isNotEmpty())
            val doc = buildString {
                append("""<kml xmlns="http://www.opengis.net/kml/2.2"><Document>""")
                points.forEach {
                    append("<Placemark><name>${xml(it.rawMention)}</name><Point><coordinates>${it.longitude},${it.latitude}</coordinates></Point></Placemark>")
                }
                append("</Document></kml>")
            }
            if (format == "kmz") {
                require(doc.toByteArray().size <= LIMIT) { "Uncompressed KML exceeds 8 MiB" }
                file("kmz","application/vnd.google-earth.kmz",pack(mapOf("doc.kml" to doc)))
            } else text("kml","application/vnd.google-earth.kml+xml",doc)
        }
        "gpx" -> {
            require(points.isNotEmpty() || roads.any { it.trackPoints.isNotEmpty() })
            text("gpx","application/gpx+xml",buildString {
                append("""<gpx version="1.1" creator="Tripventory" xmlns="http://www.topografix.com/GPX/1/1">""")
                points.forEach { append("""<wpt lat="${it.latitude}" lon="${it.longitude}"><name>${xml(it.rawMention)}</name><desc>Destination marker; not a recorded GPS track sample.</desc></wpt>""") }
                roads.filter { it.trackPoints.isNotEmpty() }.forEach { r ->
                    append("<trk><name>${xml(r.title)}</name><trkseg>")
                    r.trackPoints.sortedBy { it.sequenceNo }.forEachIndexed { index, it ->
                        if (index > 0 && it.discontinuityBefore) append("</trkseg><trkseg>")
                        append("""<trkpt lat="${it.latitude}" lon="${it.longitude}"><time>${it.recordedAt}</time></trkpt>""")
                    }
                    append("</trkseg></trk>")
                }
                append("</gpx>")
            })
        }
        else -> throw IllegalArgumentException("Unsupported export format")
    }
}

/** Preserve the original partial order on retained records, including paths through omitted flights. */
internal fun projectPortableOrder(edges: List<StoryOrderEdgeDto>, retained: Set<String>): List<StoryOrderEdgeDto> {
    val outgoing = edges.groupBy { it.beforeKey }
    val projected = linkedSetOf<StoryOrderEdgeDto>()
    for (before in retained) {
        val pending = ArrayDeque(outgoing[before].orEmpty().map { it.afterKey })
        val seen = mutableSetOf(before)
        while (pending.isNotEmpty()) {
            val after = pending.removeFirst()
            if (!seen.add(after)) continue
            if (after in retained) {
                projected += StoryOrderEdgeDto(before,after)
                require(projected.size <= 10_000) { "Exported ordering exceeds 10,000 relations" }
            } else outgoing[after].orEmpty().forEach { pending.addLast(it.afterKey) }
        }
    }
    return projected.toList()
}
