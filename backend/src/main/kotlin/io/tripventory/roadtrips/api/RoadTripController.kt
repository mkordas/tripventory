package io.tripventory.roadtrips.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.application.TrackPointInput
import io.tripventory.roadtrips.application.TripUniqueContributionService
import io.tripventory.shared.domain.TravelMode
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@RestController
@RequestMapping("/api/v1/road-trips")
class RoadTripController(
    private val roadTrips: RoadTripService,
    private val currentUser: CurrentUserProvider,
    private val uniqueContributions: TripUniqueContributionService,
) {
    /** Add a trip that already happened by listing the cities in the order they were visited. */
    @PostMapping("/historical")
    @ResponseStatus(HttpStatus.CREATED)
    fun createHistorical(
        @Valid @RequestBody request: HistoricalRoadTripRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = roadTrips.createHistorical(
        currentUser.requireUserId(), request.title, request.startsOn, request.endsOn,
        request.cityStops.map { HistoricalCityStopInput(it.geoEntityId, it.arrivalOn, it.departureOn, it.note, it.transit, it.stopId, it.visitTargetId) }, request.notes,
        request.travelMode, acceptLanguage ?: "en", request.startTime, request.endTime, request.timeZoneId, request.creationId
    )

    @PutMapping("/{tripId}/historical")
    fun updateHistorical(
        @PathVariable tripId: UUID,
        @Valid @RequestBody request: HistoricalRoadTripRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = roadTrips.updateHistorical(
        currentUser.requireUserId(), tripId, request.title, request.startsOn, request.endsOn,
        request.cityStops.map { HistoricalCityStopInput(it.geoEntityId, it.arrivalOn, it.departureOn, it.note, it.transit, it.stopId, it.visitTargetId) }, request.notes,
        request.travelMode, acceptLanguage ?: "en", request.startTime, request.endTime, request.timeZoneId, request.expectedRowVersion
    )

    /** Starts a foreground GPS capture. The device sends timestamped points in small idempotent batches. */
    @PostMapping("/recordings")
    @ResponseStatus(HttpStatus.CREATED)
    fun startRecording(
        @Valid @RequestBody request: StartRoadTripRecordingRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = roadTrips.startRecording(currentUser.requireUserId(), request.title, request.notes, request.travelMode, acceptLanguage ?: "en")

    @PostMapping("/{tripId}/points")
    fun appendPoints(@PathVariable tripId: UUID, @Valid @RequestBody request: AppendRoadTripPointsRequest) =
        roadTrips.appendTrackPoints(currentUser.requireUserId(), tripId, request.points.map {
            TrackPointInput(it.clientSampleId, it.sequenceNo, it.recordedAt, it.latitude, it.longitude,
                it.accuracyMeters, it.altitudeMeters, it.speedMetersPerSecond, it.headingDegrees, it.discontinuityBefore)
        })

    @PostMapping("/{tripId}/stop")
    fun stopRecording(
        @PathVariable tripId: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
        @RequestParam(defaultValue = "false") trackDiscontinuities: Boolean = false
    ) = roadTrips.stopRecording(currentUser.requireUserId(), tripId, acceptLanguage ?: "en").forTrackClient(trackDiscontinuities)

    @GetMapping
    fun list(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        roadTrips.list(currentUser.requireUserId(), acceptLanguage ?: "en")

    @GetMapping("/{tripId}")
    fun get(
        @PathVariable tripId: UUID,
        @RequestParam(defaultValue = "true") includePoints: Boolean,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
        @RequestParam(defaultValue = "false") trackDiscontinuities: Boolean = false
    ) = roadTrips.get(currentUser.requireUserId(), tripId, includePoints, acceptLanguage ?: "en", withFirstTime = true).forTrackClient(trackDiscontinuities)

    /** Private read-only unique atlas credit of one completed trip; nothing is written. */
    @GetMapping("/{tripId}/unique-contribution")
    fun uniqueContribution(
        @PathVariable tripId: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
    ) = ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(uniqueContributions.evaluate(currentUser.requireUserId(), tripId, acceptLanguage ?: "en"))

    @DeleteMapping("/{tripId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable tripId: UUID) = roadTrips.delete(currentUser.requireUserId(), tripId)
}

data class HistoricalRoadTripRequest(
    @field:Size(max = 160) val title: String? = null,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val startTime: java.time.LocalTime? = null,
    val endTime: java.time.LocalTime? = null,
    val timeZoneId: String? = null,
    @field:NotEmpty @field:Size(max = 200) val cityStops: List<HistoricalCityStopRequest>,
    @field:Size(max = 2000) val notes: String? = null,
    val travelMode: TravelMode = TravelMode.CAR,
    val expectedRowVersion: Long? = null,
    val creationId: UUID? = null
)

data class HistoricalCityStopRequest(
    val geoEntityId: UUID,
    val arrivalOn: LocalDate? = null,
    val departureOn: LocalDate? = null,
    @field:Size(max = 1000) val note: String? = null,
    val transit: Boolean = false,
    val stopId: UUID? = null,
    val visitTargetId: UUID? = null
)

data class StartRoadTripRecordingRequest(
    @field:Size(max = 160) val title: String? = null,
    @field:Size(max = 2000) val notes: String? = null,
    val travelMode: TravelMode = TravelMode.CAR
)

data class AppendRoadTripPointsRequest(
    @field:NotEmpty @field:Size(max = 200) val points: List<RoadTripTrackPointRequest>
)

data class RoadTripTrackPointRequest(
    val clientSampleId: UUID,
    val sequenceNo: Long,
    val recordedAt: Instant,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val headingDegrees: Double? = null,
    val discontinuityBefore: Boolean = false
)

/** Old clients draw a single polyline. Never give them geometry they cannot render safely. */
internal fun io.tripventory.roadtrips.application.RoadTripDetails.forTrackClient(supportsBreaks: Boolean):
    io.tripventory.roadtrips.application.RoadTripDetails =
    if (!supportsBreaks && trackPoints.any { it.discontinuityBefore }) copy(trackPoints = emptyList()) else this
