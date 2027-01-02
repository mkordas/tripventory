package io.tripventory.roadtrips.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
import io.tripventory.shared.journey.GpxCodec
import io.tripventory.shared.journey.GpxPoint
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * GPX 1.1 for road trips. Export is a plain read. Import is preview-only: it parses the file and proposes candidate canonical
 * cities for the start, the end and every long stay; nothing is stored until the user confirms stops through the normal
 * trip endpoints, so unconfirmed GPS points never infer a visit.
 */
@RestController
@RequestMapping("/api/v1/road-trips")
class RoadTripGpxController(
    private val roadTrips: RoadTripService,
    private val candidates: JdbcGpxCityCandidateRepository,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping("/{tripId}/gpx")
    fun export(@PathVariable tripId: UUID, @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?): ResponseEntity<String> {
        val trip = roadTrips.get(currentUser.requireUserId(), tripId, includePoints = true, languageTag = acceptLanguage ?: "en")
        val points = if (trip.captureMode == "GPS_RECORDING") {
            trip.trackPoints.map { GpxPoint(it.latitude, it.longitude, it.recordedAt.toEpochMilli(), it.altitudeMeters, it.discontinuityBefore) }
        } else {
            // A trip typed in by hand has no GPS samples; its city stops are exported in order, with no invented times.
            trip.cityStops.mapNotNull { stop -> stop.latitude?.let { lat -> stop.longitude?.let { lon -> GpxPoint(lat, lon) } } }
        }
        require(points.isNotEmpty()) { "This trip has no coordinates to export" }
        val fileName = "trip-${trip.id}.gpx"
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("application/gpx+xml"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString())
            .body(GpxCodec.write(trip.title, points))
    }

    @PostMapping("/gpx/preview", consumes = ["application/gpx+xml", "application/xml", "text/xml", "text/plain"])
    fun preview(@RequestBody gpx: String): GpxPreviewResponse {
        currentUser.requireUserId()
        require(gpx.length <= MAX_GPX_CHARS) { "The GPX file is larger than 5 MB" }
        val parsed = GpxCodec.parse(gpx)
        val all = GpxCodec.suggestStops(parsed.points)
        val warnings = parsed.warnings + if (all.size > MAX_SUGGESTIONS) listOf("Only the first $MAX_SUGGESTIONS suggested stops are shown") else emptyList()
        val suggestions = all.take(MAX_SUGGESTIONS).map { s ->
            GpxStopSuggestionResponse(
                s.kind.name, s.latitude, s.longitude, s.arrivedAtMillis?.let(java.time.Instant::ofEpochMilli), s.departedAtMillis?.let(java.time.Instant::ofEpochMilli), s.dwellMinutes,
                candidates.nearestCities(s.latitude, s.longitude, CANDIDATE_RADIUS_METERS, CANDIDATES_PER_SUGGESTION).map {
                    GpxCityCandidateResponse(it.geoEntityId, it.name, Math.round(it.distanceKm * 10) / 10.0, it.latitude, it.longitude)
                },
                candidates.nearestLandmarks(s.latitude, s.longitude, LANDMARK_RADIUS_METERS, CANDIDATES_PER_SUGGESTION).map {
                    GpxCityCandidateResponse(it.geoEntityId, it.name, Math.round(it.distanceKm * 100) / 100.0, it.latitude, it.longitude)
                }
            )
        }
        return GpxPreviewResponse(parsed.points.size, parsed.points.mapNotNull { it.timeMillis }.let { it.minOrNull()?.let(java.time.Instant::ofEpochMilli) },
            parsed.points.mapNotNull { it.timeMillis }.maxOrNull()?.let(java.time.Instant::ofEpochMilli), suggestions, warnings)
    }

    private companion object {
        const val MAX_GPX_CHARS = 5_000_000
        const val CANDIDATE_RADIUS_METERS = 25_000.0
        const val LANDMARK_RADIUS_METERS = 1_000.0
        const val CANDIDATES_PER_SUGGESTION = 3
        const val MAX_SUGGESTIONS = 40
    }
}

data class GpxPreviewResponse(
    val pointCount: Int,
    val startedAt: java.time.Instant?,
    val endedAt: java.time.Instant?,
    val suggestions: List<GpxStopSuggestionResponse>,
    val warnings: List<String>
)

data class GpxStopSuggestionResponse(
    val kind: String,
    val latitude: Double,
    val longitude: Double,
    val arrivedAt: java.time.Instant?,
    val departedAt: java.time.Instant?,
    val dwellMinutes: Long?,
    val candidateCities: List<GpxCityCandidateResponse>,
    val candidateLandmarks: List<GpxCityCandidateResponse> = emptyList()
)

data class GpxCityCandidateResponse(val geoEntityId: UUID, val name: String, val distanceKm: Double, val latitude: Double, val longitude: Double)
