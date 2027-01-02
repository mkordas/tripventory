package io.tripventory.exchange

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.common.ApiErrorCode
import io.tripventory.common.ApiErrorMessages
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCodeLineage
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.application.IataHolding
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
import io.tripventory.shared.api.*
import io.tripventory.story.application.JdbcPlaceCandidateResolver
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.ObjectMapper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.time.LocalDate
import java.time.YearMonth
import java.util.Base64
import java.util.UUID

/** TVX legs require a single physical airport throughout the inclusive span.
 * Flight entry separately permits a catalogue fallback before the first known assignment. */
internal fun coversTvxLeg(
    holdings: List<IataHolding>, airportId: UUID, start: LocalDate, end: LocalDate,
): Boolean {
    if (end < start) return false
    if (holdings.isEmpty()) return true
    var next = start
    for (row in holdings) {
        if ((row.validTo ?: LocalDate.MAX) < start || (row.validFrom ?: LocalDate.MIN) > end) continue
        if (row.airportId != airportId || !row.covers(next)) return false
        val last = row.validTo ?: LocalDate.MAX
        if (last >= end) return true
        next = last.plusDays(1)
    }
    return false
}

internal fun isPortableCountrySideCode(code: String): Boolean =
    code.matches(Regex("(?:[A-Z]{2,3}|MAP:[A-Z0-9_-]{1,80})"))

internal fun resolvePortableCountrySide(jdbc: JdbcTemplate, code: String): UUID {
    require(isPortableCountrySideCode(code))
    val values = if (code.startsWith("MAP:")) jdbc.query(
        """SELECT t.geo_entity_id FROM territorial_unit_detail t JOIN geo_entity e ON e.id=t.geo_entity_id
           WHERE e.canonical_entity_id IS NULL AND upper(trim(t.map_key))=?""",
        { rs,_ -> rs.getObject(1,UUID::class.java) },code.removePrefix("MAP:")
    ) else jdbc.query(
        """SELECT t.geo_entity_id FROM territorial_unit_detail t JOIN geo_entity e ON e.id=t.geo_entity_id
           WHERE e.canonical_entity_id IS NULL AND (t.iso_3166_1_alpha2=? OR t.iso_3166_1_alpha3=?)""",
        { rs,_ -> rs.getObject(1,UUID::class.java) },code,code
    )
    return requireNotNull(values.singleOrNull()) { "A portable country side is missing or ambiguous in this catalogue" }
}

@RestController
@RequestMapping("/api/v1/stories/exchange")
class ExchangeController(
    private val currentUser: CurrentUserProvider,
    private val exporter: ExchangeExport,
    private val resolver: JdbcPlaceCandidateResolver,
    private val nearby: JdbcGpxCityCandidateRepository,
    private val jdbc: JdbcTemplate,
    private val historicalAirports: HistoricalAirportResolver,
    private val airportLineage: AirportCodeLineage,
    private val objectMapper: ObjectMapper
) {
    @ModelAttribute
    fun preventCaching(response: HttpServletResponse) {
        response.setHeader("Cache-Control","no-store")
        response.setHeader("Pragma","no-cache")
    }

    @GetMapping("/{format}")
    fun export(@PathVariable format: String): ExchangeFile {
        require(format in SUPPORTED_EXPORT_FORMATS) { "Unsupported export format" }
        return exporter.export(currentUser.requireUserId(),format)
    }

    @PostMapping("/preview")
    fun preview(request: HttpServletRequest): ResponseEntity<Any> {
        if (request.contentLengthLong > MAX_PREVIEW_BODY_BYTES) return payloadTooLarge(request)
        val rawBytes = readBoundedBytes(request.inputStream, MAX_PREVIEW_BODY_BYTES) ?: return payloadTooLarge(request)
        val file = try {
            objectMapper.readValue(rawBytes, ExchangeFile::class.java)
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid or unsupported travel file")
        }
        return ResponseEntity.ok(previewFile(file))
    }

    internal fun previewFile(file: ExchangeFile): ExchangePreview =
        try { previewFileValidated(file) }
        catch (error: java.time.DateTimeException) { throw IllegalArgumentException("Invalid recorded travel date or time",error) }

    private fun previewFileValidated(file: ExchangeFile): ExchangePreview {
        val user = currentUser.requireUserId()
        require(file.base64.length <= ((LIMIT + 2) / 3) * 4)
        val data = Base64.getDecoder().decode(file.base64)
        var lookups = 0
        val resolvedEndpoints = mutableMapOf<Pair<TvxPlaceReference, StoryTimeDto?>, String?>()
        val drafts = try {
            readExchangeWithEndpoints(file.name, data, { place, time ->
                val key = place to time.takeIf { place.iata != null }
                if (key !in resolvedEndpoints) {
                    require(resolvedEndpoints.size < 4000)
                    resolvedEndpoints[key] = resolveEndpoint(place, time)
                }
                resolvedEndpoints[key]
            }) { ids ->
                require(++lookups <= 6000)
                val matched = ids.map { (source,id) ->
                    require(id.length in 1..120)
                    if (source == "airport_ident") {
                        return@map requireNotNull(jdbc.query(
                            "SELECT geo_entity_id FROM airport_detail WHERE source_ident=?",
                            { rs, _ -> rs.getString(1) }, id
                        ).singleOrNull())
                    }
                    require(source in setOf("geonames", "unesco_whc", "wikidata", "tripventory_curated_sight"))
                    requireNotNull(jdbc.query(
                        """SELECT DISTINCT c.id FROM geo_entity_external_id x
                           JOIN geo_entity g ON g.id = x.geo_entity_id
                           JOIN geo_entity c ON c.id = coalesce(g.canonical_entity_id,g.id)
                           WHERE x.source_code = ? AND x.external_id = ?
                             AND c.canonical_entity_id IS NULL
                             AND c.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                             AND c.entity_type IN ('CITY','ATTRACTION','TERRITORIAL_UNIT','AIRPORT','TRANSPORT_HUB')""",
                        { rs,_ -> rs.getString(1) },source.uppercase(),id
                    ).singleOrNull())
                }.distinct()
                require(matched.size == 1)
                matched.single()
            }
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid or unsupported travel file")
        }
        val places = mutableMapOf<Pair<String,String?>,JdbcPlaceCandidateResolver.Resolution>()
        val resolved = drafts.map { j ->
            j.copy(visits = j.visits.map { v ->
                val explicitId = v.geoEntityId?.let(UUID::fromString)?.toString()
                val coordinatesOnly = v.latitude != null && v.rawMention == "${v.latitude}, ${v.longitude}"
                val result = if (coordinatesOnly || explicitId != null) JdbcPlaceCandidateResolver.Resolution(null,emptyList(),true)
                else places.getOrPut(v.rawMention to v.countryCode) {
                    resolver.resolve(v.rawMention,countryHint = v.countryCode)
                }
                require(v.entityType == null || v.entityType in setOf("CITY","ATTRACTION","TERRITORIAL_UNIT"))
                val matching = result.candidates.filter { v.entityType == null || it.entityType == v.entityType }
                val spatial = if (explicitId != null || v.latitude == null || v.longitude == null ||
                    (v.entityType != null && v.entityType != "CITY")) emptyList() else
                    nearby.nearestCities(v.latitude!!,v.longitude!!,25000.0,5).map {
                        StoryCandidatePlaceDto(it.geoEntityId.toString(),it.name,it.name,"CITY",
                            latitude = it.latitude,longitude = it.longitude)
                    }
                val all = (matching + spatial).distinctBy { it.geoEntityId }
                val countryMatches = if (v.countryCode == null || all.isEmpty()) all.map { it.geoEntityId }.toSet()
                    else matchingCountryIds(all.map { it.geoEntityId }, v.countryCode!!)
                val candidates = all.filter { it.geoEntityId in countryMatches }
                val exact = matching.filter { it.similarity == 1.0 && it.geoEntityId in countryMatches }
                // An explicit canonical ID survives name translations and historical spellings.
                // Type, geographic evidence and country remain independently checked.
                val named = if (explicitId == null) exact.singleOrNull() else {
                    val identified = requireNotNull(explicitPlace(explicitId)) { "The recorded place is no longer canonical" }
                    require(identified.entityType in setOf("CITY", "ATTRACTION", "TERRITORIAL_UNIT"))
                    require(v.entityType == null || v.entityType == identified.entityType)
                    require(v.countryCode == null || explicitId in matchingCountryIds(listOf(explicitId),v.countryCode!!))
                    identified
                }
                val best = named?.takeIf { p ->
                    v.latitude == null || (p.latitude != null && p.longitude != null &&
                        kotlin.math.abs(p.latitude!! - v.latitude!!) < 0.01 &&
                        kotlin.math.abs(p.longitude!! - v.longitude!!) < 0.01)
                }
                require(explicitId == null || best != null) { "The recorded place coordinates do not match its canonical identity" }
                val sideIds = if (v.countrySideCodes.isEmpty()) v.countrySideIds else {
                    require(v.countrySideCodes.size <= 8 && v.countrySideCodes.distinct().size == v.countrySideCodes.size)
                    v.countrySideCodes.map { code -> resolvePortableCountrySide(jdbc,code).toString() }
                }
                if (sideIds.isNotEmpty()) {
                    require(sideIds.size <= 8 && sideIds.distinct().size == sideIds.size)
                    require(best != null && explicitId == best.geoEntityId) {
                        "Explicit country sides require the same confirmed place identity"
                    }
                    val sides = sideIds.map(UUID::fromString).toSet()
                    require(validCountrySideIds(best.geoEntityId, sides) == sides) {
                        "A country side is no longer a matching canonical country for this place"
                    }
                }
                v.copy(geoEntityId = best?.geoEntityId, displayName = best?.displayName,
                    entityType = best?.entityType ?: v.entityType, candidates = if (explicitId == null) candidates else listOf(requireNotNull(best)),needsResolution = best == null,
                    countrySideIds = sideIds)
            }, flights = j.flights.map { f ->
                val span = flightDateSpan(f.timePrecision, f.departureDate)
                val coarse = f.timePrecision.uppercase() in setOf("MONTH", "YEAR")
                require(!coarse || (f.departureTime == null && f.arrivalTime == null && f.arrivalDate == null))
                require(f.status in setOf("COMPLETED", "PLANNED") ||
                    (f.status == "DIVERTED" && f.portableFlight != null))
                val arrivalReview = f.portableFlight?.arrivalDateNeedsReview == true
                require(!arrivalReview || (f.portableFlight?.legacyScheduledOnly == true &&
                    f.timePrecision.uppercase() == "DATE_ONLY" && f.arrivalDate == null))
                val arrivalSpan = if (coarse) span else f.arrivalDate?.let { flightDateSpan(f.timePrecision, it) } ?: span
                if (f.timePrecision.uppercase() == "EXACT_INSTANT") {
                    require(f.arrivalDate != null && f.departureTime != null && f.arrivalTime != null)
                    java.time.LocalTime.parse(requireNotNull(f.departureTime))
                    java.time.LocalTime.parse(requireNotNull(f.arrivalTime))
                } else require(f.departureTime == null && f.arrivalTime == null)
                val (originId, originOptions) = resolveAirportEndpoint(f.originIata, span, "Origin")
                val arrivalDateOptions = if (!arrivalReview) emptyList() else {
                    val sourceCode = requireNotNull(f.destinationIata)
                    (0L..2L).map { span.first.plusDays(it) }.filter { it.year in 1..9999 }.mapNotNull { day ->
                        // Legacy file gives only departure date. Resolve each possible recorded arrival day independently.
                        try {
                            val (id, options) = resolveAirportEndpoint(sourceCode, day to day, "Destination")
                            StoryFlightArrivalDateOptionDto(day.toString(), sourceCode, id, options)
                        } catch (_: IllegalArgumentException) { null }
                          catch (_: NotFoundException) { null }
                    }
                }
                val (destId, destOptions) = if (arrivalReview) null to emptyList<AirportOptionDto>()
                    else resolveAirportEndpoint(f.destinationIata, arrivalSpan, "Destination")
                val portable = f.portableFlight?.let { facts ->
                    require(f.status in setOf("COMPLETED", "DIVERTED"))
                    require(f.status == "DIVERTED" || facts.actualDestinationCode == null)
                    require(facts.actualDestinationCode != null || f.status != "DIVERTED" ||
                        f.timePrecision.uppercase() == "EXACT_INSTANT")
                    val scheduledDeparture = facts.scheduledDeparture?.let(::parsePortableFlightMoment)
                    val scheduledArrival = facts.scheduledArrival?.let(::parsePortableFlightMoment)
                    val actualDeparture = facts.actualDeparture?.let(::parsePortableFlightMoment)
                    val actualArrival = facts.actualArrival?.let(::parsePortableFlightMoment)
                    if (f.timePrecision.uppercase() == "EXACT_INSTANT" && !facts.legacyScheduledOnly) {
                        val dep = requireNotNull(scheduledDeparture)
                        val arr = requireNotNull(scheduledArrival)
                        require(dep.local.toLocalDate() == span.first && arr.local.toLocalDate() == arrivalSpan.first &&
                            dep.local.toLocalTime() == java.time.LocalTime.parse(requireNotNull(f.departureTime)) &&
                            arr.local.toLocalTime() == java.time.LocalTime.parse(requireNotNull(f.arrivalTime)))
                        require(dep.instant.isBefore(arr.instant) &&
                            (actualDeparture?.instant ?: dep.instant).isBefore(actualArrival?.instant ?: arr.instant))
                    } else if (f.timePrecision.uppercase() != "EXACT_INSTANT") {
                        require(scheduledDeparture == null && scheduledArrival == null && actualDeparture == null && actualArrival == null)
                        if (coarse && !facts.legacyScheduledOnly) require(facts.departureSpanStart == span.first.toString() &&
                            facts.departureSpanEnd == span.second.toString())
                        if (!coarse && !arrivalReview) require(f.arrivalDate != null)
                    }
                    val actualDate = actualArrival?.local?.toLocalDate()
                    val actualSpan = if (coarse) span else actualDate?.let { it to it } ?: arrivalSpan
                    val (actualId, actualOptions) = if (facts.actualDestinationCode == null) null to emptyList()
                        else resolveAirportEndpoint(facts.actualDestinationCode, actualSpan, "Actual destination")
                    facts.copy(actualDestinationAirportId = actualId, actualDestinationOptions = actualOptions,
                        arrivalDateOptions = arrivalDateOptions)
                }
                f.copy(
                    portableFlight = portable,
                    departureDate = span.first.toString(),
                    arrivalDate = f.arrivalDate?.let { arrivalSpan.first.toString() },
                    originAirportId = originId,
                    destinationAirportId = destId,
                    originOptions = originOptions,
                    destinationOptions = destOptions,
                    needsPassengerConfirmation = true
                )
            })
        }
        val operation = UUID.nameUUIDFromBytes("exchange-v1:$user:".toByteArray() + data)
        return ExchangePreview(resolved,operation.toString())
    }

    private fun resolveEndpoint(ref: TvxPlaceReference, time: StoryTimeDto?): String? {
        val id = if (ref.iata != null) {
            val start = LocalDate.parse(requireNotNull(time?.startsOn))
            val end = time?.endsOn?.let { LocalDate.parse(it) } ?: start
            require(!end.isBefore(start))
            requireNotNull(resolveAirportEndpoint(ref.iata, start to end, "Leg").first) {
                "Ambiguous airport on the recorded dates"
            }.also { resolved ->
                val airportId = UUID.fromString(resolved)
                require(coversTvxLeg(airportLineage.holdings(ref.iata), airportId, start, end)) {
                    "Airport code is not assigned throughout the recorded dates"
                }
                require(airportLineage.closure(airportId)?.closedOn?.isBefore(end) != true) {
                    "Airport closed before the end of the recorded dates"
                }
            }
        } else ref.id
        fun matches(point: StoryCandidatePlaceDto): Boolean =
            (ref.type == null || point.entityType == ref.type) &&
                (ref.latitude == null || (point.latitude != null && point.longitude != null &&
                    kotlin.math.abs(point.latitude!! - ref.latitude) < 0.01 &&
                    kotlin.math.abs(point.longitude!! - requireNotNull(ref.longitude)) < 0.01))
        if (id != null) {
            val point = requireNotNull(explicitPlace(UUID.fromString(id).toString()))
            require(matches(point))
            require(ref.country == null || point.geoEntityId in matchingCountryIds(listOf(point.geoEntityId), ref.country))
            return point.geoEntityId
        }
        // A legacy label or an uncertain suggestion must never become an inferred stop.
        val name = ref.name ?: return null
        val country = ref.country ?: return null
        if (ref.type == "AIRPORT") return null
        val candidates = if (ref.type == "TRANSPORT_HUB") {
            jdbc.query(
                """SELECT id FROM geo_entity WHERE entity_type='TRANSPORT_HUB' AND canonical_name=?
                   AND canonical_entity_id IS NULL AND lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED') LIMIT 2""",
                { rs, _ -> rs.getString(1) }, name
            ).singleOrNull()?.let { listOfNotNull(explicitPlace(it)) }.orEmpty()
        } else resolver.resolve(name, countryHint = country).candidates
        val ids = candidates.filter { it.similarity == 1.0 && matches(it) }.map { it.geoEntityId }.distinct()
        return if (ids.isEmpty()) null else matchingCountryIds(ids, country).singleOrNull()
    }

    private fun explicitPlace(id: String): StoryCandidatePlaceDto? = jdbc.query(
        """SELECT e.id,e.canonical_name,e.entity_type,
                  ST_Y(ST_PointOnSurface(g.geom)) AS latitude,ST_X(ST_PointOnSurface(g.geom)) AS longitude
             FROM geo_entity e LEFT JOIN geo_entity_geometry g
               ON g.geo_entity_id=e.id AND g.geometry_role='PRIMARY'
            WHERE e.id=? AND e.canonical_entity_id IS NULL
              AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
              AND e.entity_type IN ('CITY','ATTRACTION','TERRITORIAL_UNIT','AIRPORT','TRANSPORT_HUB')""",
        { rs,_ -> StoryCandidatePlaceDto(rs.getString(1),rs.getString(2),rs.getString(2),rs.getString(3),
            latitude=rs.getObject("latitude",Double::class.javaObjectType),
            longitude=rs.getObject("longitude",Double::class.javaObjectType)) }, CuratedSightCatalogLoader.currentId(UUID.fromString(id))
    ).singleOrNull()

    private fun matchingCountryIds(ids: List<String>, code: String): Set<String> = jdbc.query(
        """WITH RECURSIVE ancestors(place_id,id,depth) AS (
               SELECT id,id,0 FROM geo_entity WHERE id = ANY(?::uuid[])
               UNION
               SELECT a.place_id,r.parent_geo_entity_id,a.depth+1
                 FROM ancestors a JOIN geo_entity_relationship r ON r.child_geo_entity_id=a.id
                WHERE a.depth<4)
           SELECT DISTINCT a.place_id FROM (
               SELECT place_id,id FROM ancestors
               UNION ALL
               SELECT d.geo_entity_id,d.country_geo_entity_id FROM airport_detail d
               WHERE d.geo_entity_id=ANY(?::uuid[])
           ) a
             JOIN territorial_unit_detail t ON t.geo_entity_id=a.id
            WHERE upper(t.iso_3166_1_alpha2)=? OR upper(t.iso_3166_1_alpha3)=?""",
        { rs,_ -> rs.getString(1) }, ids.map(UUID::fromString).toTypedArray(), ids.map(UUID::fromString).toTypedArray(), code.uppercase(),code.uppercase()
    ).toSet()

    private fun validCountrySideIds(placeId: String, sides: Set<UUID>): Set<UUID> = jdbc.query(
        """WITH RECURSIVE ancestors(id,depth) AS (
               SELECT parent_geo_entity_id,1 FROM geo_entity_relationship WHERE child_geo_entity_id=?
               UNION
               SELECT r.parent_geo_entity_id,a.depth+1 FROM ancestors a
                 JOIN geo_entity_relationship r ON r.child_geo_entity_id=a.id WHERE a.depth<4)
           SELECT DISTINCT a.id FROM ancestors a JOIN geo_entity e ON e.id=a.id
            WHERE a.id=ANY(?::uuid[]) AND e.entity_type='TERRITORIAL_UNIT' AND e.canonical_entity_id IS NULL""",
        { rs,_ -> rs.getObject(1,UUID::class.java) }, UUID.fromString(placeId), sides.toTypedArray()
    ).toSet()

    private fun flightDateSpan(precision: String, input: String?): Pair<LocalDate, LocalDate> {
        val raw = requireNotNull(input?.trim()?.takeIf { it.isNotEmpty() }) {
            "A flight date is required before importing"
        }
        return when (precision.uppercase()) {
            "YEAR" -> {
                require(raw.matches(Regex("[0-9]{4}(?:-01-01)?")))
                val year = raw.take(4).toInt()
                LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31)
            }
            "MONTH" -> {
                require(raw.matches(Regex("[0-9]{4}-(0[1-9]|1[0-2])(?:-01)?")))
                val ym = YearMonth.parse(raw.take(7))
                ym.atDay(1) to ym.atEndOfMonth()
            }
            "EXACT_INSTANT", "DATE_ONLY" -> {
                require(raw.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
                val date = LocalDate.parse(raw)
                date to date
            }
            else -> throw IllegalArgumentException("Invalid flight time precision")
        }
    }

    private fun resolveAirportEndpoint(
        code: String?,
        span: Pair<LocalDate, LocalDate>,
        label: String
    ): Pair<String?, List<AirportOptionDto>> {
        val ident = requireNotNull(code?.trim()?.uppercase()) { "$label airport code is required" }
        require(ident.matches(Regex("[A-Z0-9_-]{2,16}"))) { "Invalid airport code" }
        val (start, end) = span
        return try {
            val resolved = if (start == end) {
                historicalAirports.resolve(ident, start, label)
            } else {
                historicalAirports.resolveCoarse(ident, start, end, label)
            }
            resolved.airport.geoEntityId.toString() to emptyList()
        } catch (error: IllegalArgumentException) {
            if (ident.length == 3) {
                val options = airportLineage.holdings(ident)
                    .filter { (it.validFrom == null || !it.validFrom.isAfter(end)) && (it.validTo == null || !it.validTo.isBefore(start)) }
                    .distinctBy { it.airportId }
                if (options.size > 1) {
                    val choices = options.mapNotNull { holding ->
                        holding.icao?.takeIf { it.length != 3 }?.let {
                            AirportOptionDto(holding.airportId.toString(), it, holding.name)
                        }
                    }
                    require(choices.size == options.size) { "One of the historical airport identities lacks a stable identifier" }
                    return null to choices
                }
            }
            throw error
        }
    }

    private fun payloadTooLarge(request: HttpServletRequest): ResponseEntity<Any> {
        val status = HttpStatus.valueOf(413)
        val detail = ProblemDetail.forStatusAndDetail(
            status,
            ApiErrorMessages.message(ApiErrorCode.PAYLOAD_TOO_LARGE, request.getHeader(HttpHeaders.ACCEPT_LANGUAGE))
        ).apply {
            type = URI.create("https://tripventory.app/problems/413")
            title = status.reasonPhrase
            setProperty("code", ApiErrorCode.PAYLOAD_TOO_LARGE.key)
        }
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(detail)
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val remaining = minOf(buffer.size, (maxBytes + 1) - total)
            val read = stream.read(buffer, 0, remaining)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        internal const val MAX_PREVIEW_BODY_BYTES = ((LIMIT + 2) / 3) * 4 + 64 * 1024
        internal val SUPPORTED_EXPORT_FORMATS = setOf(
            "tvx", "csv", "zip", "gpx", "geojson", "kml", "kmz", "openflights", "flightmemory", "ics"
        )
    }
}
