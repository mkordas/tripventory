package io.tripventory.autopilot

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.AutoVisitStatusDto
import io.tripventory.shared.api.AutoVisitSuppressionDto
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.FlightSplitResponseDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import io.tripventory.shared.api.UpsertRoadTripSegmentsRequestDto
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/road-trips")
class RoadTripSegmentController(
    private val currentUser: CurrentUserProvider,
    private val segments: RoadTripSegmentService
) {
    @GetMapping("/{tripId}/segments")
    fun list(@PathVariable tripId: UUID): List<RoadTripSegmentDto> =
        segments.listSegments(currentUser.requireUserId(), tripId)

    @PutMapping("/{tripId}/segments")
    fun upsert(@PathVariable tripId: UUID, @RequestBody request: UpsertRoadTripSegmentsRequestDto): List<RoadTripSegmentDto> =
        segments.upsertSegments(currentUser.requireUserId(), tripId, request.segments)

    @PatchMapping("/{tripId}/metadata")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateMetadata(@PathVariable tripId: UUID, @RequestBody request: UpdateRoadTripMetadataRequestDto) {
        segments.updateMetadata(currentUser.requireUserId(), tripId, request)
    }

    @PostMapping("/{tripId}/split")
    fun split(@PathVariable tripId: UUID, @RequestBody request: SplitRoadTripRequestDto): Map<String, String> =
        segments.splitTrip(currentUser.requireUserId(), tripId, request)

    @PostMapping("/merge")
    fun merge(@RequestBody request: MergeRoadTripsRequestDto): Map<String, String> =
        segments.mergeTrips(currentUser.requireUserId(), request)

    @PostMapping("/{tripId}/flight-split")
    fun flightSplit(@PathVariable tripId: UUID, @RequestBody request: FlightSplitRequestDto): FlightSplitResponseDto =
        segments.flightSplit(currentUser.requireUserId(), tripId, request)

    @PostMapping("/{tripId}/undo")
    fun undo(@PathVariable tripId: UUID): Map<String, Any> =
        segments.undoLastOp(currentUser.requireUserId(), tripId)
}

@RestController
@RequestMapping("/api/v1/visits/auto")
class AutoVisitManagementController(
    private val currentUser: CurrentUserProvider,
    private val service: AutoVisitManagementService
) {
    @GetMapping("/status")
    fun status(): AutoVisitStatusDto = service.status(currentUser.requireUserId())

    @GetMapping("/suppressions")
    fun suppressions(): List<AutoVisitSuppressionDto> = service.listSuppressions(currentUser.requireUserId())

    @DeleteMapping("/suppressions/{geoEntityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun clearSuppression(@PathVariable geoEntityId: UUID) {
        service.clearSuppression(currentUser.requireUserId(), geoEntityId)
    }

    @PostMapping("/suppressions/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun resetSuppressions() {
        service.resetAllSuppressions(currentUser.requireUserId())
    }

    @PostMapping("/revoke-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeAll() {
        service.revokeAll(currentUser.requireUserId())
    }
}

@RestController
@RequestMapping("/api/v1/autopilot")
class AutopilotPreferencesController(
    private val currentUser: CurrentUserProvider,
    private val service: AutopilotPreferencesService
) {
    @GetMapping("/preferences")
    fun get(): AutopilotPreferencesDto = service.get(currentUser.requireUserId())

    @PutMapping("/preferences")
    fun update(@RequestBody request: AutopilotPreferencesDto): AutopilotPreferencesDto =
        service.update(currentUser.requireUserId(), request)

    @PostMapping("/quality-counters")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun qualityCounter(@RequestBody request: AutopilotQualityCounterRequestDto) {
        service.recordQualityCounter(currentUser.requireUserId(), request)
    }
}

@RestController
@RequestMapping("/api/v1/travel-together")
class TravelTogetherController(
    private val currentUser: CurrentUserProvider,
    private val service: TravelTogetherService
) {
    @GetMapping("/shares")
    fun listShares(): List<TravelTogetherShareDto> = service.listShares(currentUser.requireUserId())

    @PostMapping("/shares")
    @ResponseStatus(HttpStatus.CREATED)
    fun createShare(@RequestBody request: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto =
        service.createShare(currentUser.requireUserId(), request)

    @PostMapping("/shares/{shareId}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    fun createInvite(@PathVariable shareId: UUID, @RequestBody request: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto =
        service.createInvite(currentUser.requireUserId(), shareId, request)

    @DeleteMapping("/shares/{shareId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeShare(@PathVariable shareId: UUID) {
        service.revokeShare(currentUser.requireUserId(), shareId)
    }
}

@RestController
class PublicTravelTogetherController(private val service: TravelTogetherService) {
    @GetMapping("/api/v1/public/travel-together")
    fun readPublic(@RequestHeader(TravelTogetherService.HEADER_NAME, required = false) token: String?): PublicTravelTogetherViewDto =
        service.readPublic(token)
}
