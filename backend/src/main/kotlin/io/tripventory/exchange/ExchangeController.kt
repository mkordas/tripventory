package io.tripventory.exchange

import io.tripventory.common.ApiErrorCode
import io.tripventory.common.ApiErrorMessages
import io.tripventory.geography.application.AirportCodeLineage
import io.tripventory.geography.application.HistoricalAirportResolver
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

    internal fun previewFile(file: ExchangeFile): ExchangePreview {
        val user = currentUser.requireUserId()
        require(file.base64.length <= ((LIMIT + 2) / 3) * 4)
        val data = Base64.getDecoder().decode(file.base64)
        var lookups = 0
        val drafts = try {
            readExchange(file.name,data) { ids ->
                require(++lookups <= 2000)
                val matched = ids.filterKeys { it in setOf("geonames","unesco_whc","wikidata") }.mapNotNull { (source,id) ->
                    require(id.length in 1..120)
                    jdbc.query(
                        """SELECT coalesce(g.canonical_entity_id,g.id) FROM geo_entity_external_id x
                           JOIN geo_entity g ON g.id = x.geo_entity_id WHERE x.source_code = ? AND x.external_id = ?""",
                        { rs,_ -> rs.getString(1) },source.uppercase(),id
                    ).singleOrNull()
                }.distinct()
                require(matched.size <= 1)
                matched.singleOrNull()
            }
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid or unsupported travel file")
        }
        val places = mutableMapOf<Pair<String,String?>,JdbcPlaceCandidateResolver.Resolution>()
        val resolved = drafts.map { j ->
            j.copy(visits = j.visits.map { v ->
                val coordinatesOnly = v.latitude != null && v.rawMention == "${v.latitude}, ${v.longitude}"
                val result = if (coordinatesOnly) JdbcPlaceCandidateResolver.Resolution(null,emptyList(),true)
                else places.getOrPut(v.rawMention to v.countryCode) {
                    resolver.resolve(v.rawMention,countryHint = v.countryCode)
                }
                val matching = result.candidates.filter { v.entityType == null || it.entityType == v.entityType }
                val spatial = run {
                    if (v.latitude == null || v.longitude == null) emptyList() else
                        nearby.nearestCities(v.latitude!!,v.longitude!!,25000.0,5).map {
                            StoryCandidatePlaceDto(it.geoEntityId.toString(),it.name,it.name,"CITY",
                                latitude = it.latitude,longitude = it.longitude)
                        }
                }
                val candidates = (matching + spatial).distinctBy { it.geoEntityId }
                val exact = matching.filter { it.similarity == 1.0 &&
                    (v.countryCode == null || it.countryCode.equals(v.countryCode,true)) }
                val named = exact.singleOrNull { it.geoEntityId == v.geoEntityId } ?: exact.singleOrNull()
                val best = named?.takeIf { p ->
                    v.latitude == null || spatial.any { it.geoEntityId == p.geoEntityId } ||
                        (p.latitude != null && p.longitude != null &&
                            kotlin.math.abs(p.latitude!! - v.latitude!!) < 0.01 && kotlin.math.abs(p.longitude!! - v.longitude!!) < 0.01)
                }
                v.copy(geoEntityId = best?.geoEntityId, displayName = best?.displayName,entityType = best?.entityType,
                    candidates = candidates,needsResolution = best == null)
            }, flights = j.flights.map { f ->
                val span = flightDateSpan(f)
                val (originId, originOptions) = resolveAirportEndpoint(f.originIata, span, "Origin")
                val (destId, destOptions) = resolveAirportEndpoint(f.destinationIata, span, "Destination")
                f.copy(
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

    private fun flightDateSpan(flight: StoryFlightDraftDto): Pair<LocalDate, LocalDate> {
        val raw = requireNotNull(flight.departureDate?.trim()?.takeIf { it.isNotEmpty() }) {
            "A flight date is required before importing"
        }
        return when (flight.timePrecision.uppercase()) {
            "YEAR" -> {
                val year = raw.take(4).toInt()
                LocalDate.of(year, 1, 1) to LocalDate.of(year, 12, 31)
            }
            "MONTH" -> {
                val ym = YearMonth.parse(raw.take(7))
                ym.atDay(1) to ym.atEndOfMonth()
            }
            else -> {
                val date = LocalDate.parse(raw.take(10))
                date to date
            }
        }
    }

    private fun resolveAirportEndpoint(
        code: String?,
        span: Pair<LocalDate, LocalDate>,
        label: String
    ): Pair<String?, List<AirportOptionDto>> {
        val ident = requireNotNull(code?.trim()?.uppercase()) { "$label airport code is required" }
        require(ident.matches(Regex("[A-Z0-9]{3,4}"))) { "Invalid airport code" }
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
                    return null to options.map { AirportOptionDto(it.airportId.toString(), it.icao ?: it.iata, it.name) }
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
