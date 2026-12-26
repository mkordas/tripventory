package io.tripventory.exchange

import io.tripventory.archive.infrastructure.jdbc.JdbcPersonalArchiveRepository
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
    private val objectMapper: ObjectMapper
) {
    @Transactional(readOnly = true)
    fun export(user: UUID, format: String): ExchangeFile {
        val history = journeys.list(user)
        val members = history.flatMap { it.members }.map { it.activityId }.toSet()
        val airportCodes = jdbc.query(
            """SELECT DISTINCT a.geo_entity_id, a.source_ident
               FROM airport_detail a JOIN flight_activity f
               ON a.geo_entity_id IN (f.origin_airport_id,f.destination_airport_id) WHERE f.user_id = ?""",
            { rs,_ -> rs.getString(1) to rs.getString(2) },user
        ).toMap()
        val flights = archive.loadFlights(user)
            .filter { it.deletedAt == null && it.activityStatus != "SOFT_DELETED" && it.flightStatus == "COMPLETED" }
            .map { it.copy(originAirportIata = it.originAirportIata ?: airportCodes[it.originAirportId],
                destinationAirportIata = it.destinationAirportIata ?: airportCodes[it.destinationAirportId]) }
            .associateBy { it.activityId }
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
                orderEdges = j.orderEdges.filter { it.beforeKey in keys && it.afterKey in keys })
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
            """SELECT v.id, v.time_meta::text AS time_meta,
                      COALESCE(
                        (SELECT t.iso_3166_1_alpha2 FROM territorial_unit_detail t WHERE t.geo_entity_id = v.geo_entity_id),
                        (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r
                           JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                          WHERE r.child_geo_entity_id = v.geo_entity_id AND t.iso_3166_1_alpha2 IS NOT NULL
                          ORDER BY r.parent_geo_entity_id LIMIT 1)
                      ) AS country_code
                 FROM visit_episode v
                WHERE v.user_id = ? AND v.id = ANY(?::uuid[])""",
            { rs, _ -> rs.getString("id") to (rs.getString("time_meta") to rs.getString("country_code")) },
            user, standaloneIds.toTypedArray()
        ).toMap()
        val otherVisits = standaloneVisits.map {
            val (rawMeta, countryCode) = standaloneMeta[it.visitId] ?: (null to null)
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
                countryCode = countryCode, notes = it.notes,countrySideIds = it.countryScopeIds, time = time)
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
        val records = trips.filter { it.visits.isNotEmpty() || it.flights.isNotEmpty() || it.legs.isNotEmpty() }.map { j ->
            j.copy(visits = j.visits.map { v ->
                coords[v.geoEntityId]?.let { v.copy(latitude = it.first,longitude = it.second) } ?: v
            })
        }
        val ids = records.flatMap { it.visits }.mapNotNull { it.geoEntityId }.distinct()
        val refs = if (format != "tvx" || ids.isEmpty()) emptyMap() else jdbc.query(
            """SELECT geo_entity_id,lower(source_code),external_id FROM geo_entity_external_id
               WHERE geo_entity_id = ANY(?::uuid[]) AND source_code IN ('GEONAMES','UNESCO_WHC','WIKIDATA')
               ORDER BY geo_entity_id,source_code,external_id""",
            { rs,_ -> Triple(rs.getString(1),rs.getString(2),rs.getString(3)) },ids.map(UUID::fromString).toTypedArray()
        ).groupBy { it.first }.mapValues { (_, rows) -> rows.associate { it.second to it.third } }
        return writeExchange(format,records,roads,refs)
    }

    internal fun flightDraft(flight: ArchiveFlightDto, key: String) = flight.draft(key)

    private fun ArchiveFlightDto.draft(key: String) = StoryFlightDraftDto(key,originIata = originAirportIata,
        destinationIata = destinationAirportIata,flightNumber = flightNumber,timePrecision = timePrecision,
        departureDate = scheduledDepartureDate ?: departureSpanStart ?: scheduledDepartureLocal?.take(10),
        arrivalDate = scheduledArrivalDate ?: scheduledArrivalLocal?.take(10),
        departureTime = scheduledDepartureLocal?.takeIf { 'T' in it }?.substringAfter('T')?.ifBlank { null },
        arrivalTime = scheduledArrivalLocal?.takeIf { 'T' in it }?.substringAfter('T')?.ifBlank { null })
}

private val invalidXmlControlChars = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")
internal fun sanitizeXml(value: String) = value.replace(invalidXmlControlChars, "").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
private fun xml(value: String) = sanitizeXml(value)

internal fun writeExchange(format: String, trips: List<StoryJourneyDraftDto>, roads: List<ArchiveRoadTripDto> = emptyList(),
                           externalIds: Map<String,ExternalIds> = emptyMap()): ExchangeFile {
    val visits = trips.flatMap { it.visits }
    val points = visits.filter { it.latitude != null && it.longitude != null }
    fun file(ext: String, mime: String, bytes: ByteArray): ExchangeFile {
        require(bytes.size <= LIMIT)
        return ExchangeFile("past-trips.$ext",Base64.getEncoder().encodeToString(bytes),mime)
    }
    fun text(ext: String, mime: String, value: String) = file(ext,mime,value.toByteArray())
    require(trips.isNotEmpty() || format == "gpx" && roads.any { it.trackPoints.isNotEmpty() })
    return when (format) {
        "tvx" -> text("tvx.json","application/json",tvx(trips,externalIds))
        "csv" -> {
            require(visits.isNotEmpty())
            text("csv","text/csv",tables(trips).getValue("visits.csv"))
        }
        "zip" -> file("zip","application/zip",pack(tables(trips)))
        "openflights","flightmemory" -> text("$format.csv","text/csv",flightCsv(trips,format == "flightmemory"))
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
            if (format == "kmz") file("kmz","application/vnd.google-earth.kmz",pack(mapOf("doc.kml" to doc)))
            else text("kml","application/vnd.google-earth.kml+xml",doc)
        }
        "gpx" -> {
            require(points.isNotEmpty() || roads.any { it.trackPoints.isNotEmpty() })
            text("gpx","application/gpx+xml",buildString {
                append("""<gpx version="1.1" creator="Tripventory" xmlns="http://www.topografix.com/GPX/1/1">""")
                points.forEach { append("""<wpt lat="${it.latitude}" lon="${it.longitude}"><name>${xml(it.rawMention)}</name></wpt>""") }
                roads.filter { it.trackPoints.isNotEmpty() }.forEach { r ->
                    append("<trk><name>${xml(r.title)}</name><trkseg>")
                    r.trackPoints.sortedBy { it.sequenceNo }.forEach {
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
