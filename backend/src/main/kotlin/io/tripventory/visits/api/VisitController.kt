package io.tripventory.visits.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.demo.isDemoAuthentication
import org.springframework.web.server.ResponseStatusException
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.visits.application.AutoVisitCommitService
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.UpdateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.application.VisitTimelineService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitSource
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@RestController
@RequestMapping("/api/v1/visits")
class VisitController(
    private val visits: VisitEpisodeService,
    private val timeline: VisitTimelineService,
    private val currentUser: CurrentUserProvider,
    private val autoVisits: AutoVisitCommitService,
    private val sync: SyncMutationService,
) {
    @PostMapping("/auto/consent-epochs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun upsertConsentEpoch(@Valid @RequestBody request: AutoVisitConsentEpochRequest) {
        autoVisits.upsertConsentEpoch(currentUser.requireUserId(), request.toCommand())
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @Valid @RequestBody request: CreateVisitRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
        @RequestParam(required = false) clientMutationId: UUID? = null,
    ): VisitEpisodeResponse {
        val userId = currentUser.requireUserId()
        val source = request.source ?: VisitSource.MANUAL_USER
        if (isDemoAuthentication() && (source != VisitSource.MANUAL_USER || request.autoVisitReceipt != null)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        }
        val episode = if (clientMutationId != null) {
            require(source == VisitSource.MANUAL_USER && request.autoVisitReceipt == null) {
                "Client mutation IDs on this endpoint are for manual visits only"
            }
            val receipt = sync.apply(userId, SyncMutationCommand(
                clientMutationId, "VISIT_CREATE",
                visit = SyncVisitPayload(request.geoEntityId, request.precision, request.startsOn, request.endsOn,
                    request.stayGroupId, request.parentEpisodeId, request.notes, request.countryGeoEntityIds,
                    request.firstVisitOnly, source),
                requireManualVisitFingerprint = true,
            ))
            visits.findOne(userId, UUID.fromString(receipt["id"].asString()))
        } else {
            visits.create(userId, CreateVisitCommand(
                request.geoEntityId, request.precision, request.startsOn, request.endsOn,
                request.stayGroupId, request.parentEpisodeId, request.notes, source,
                request.countryGeoEntityIds, request.firstVisitOnly, request.autoVisitReceipt?.toDomain(),
            ))
        }
        // The app checks that the answer is about the id it sent, which may be a replaced one.
        return episode.toResponse(visits.placeName(episode.geoEntityId, acceptLanguage ?: "en")).copy(geoEntityId = request.geoEntityId)
    }

    @PatchMapping("/{id}")
    fun update(
        @PathVariable id: UUID,
        @Valid @RequestBody request: UpdateVisitRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ) = visits.update(
        currentUser.requireUserId(), id,
        UpdateVisitCommand(request.rowVersion, request.precision, request.startsOn, request.endsOn, request.notes, request.countryGeoEntityIds)
    ).let { it.toResponse(visits.placeName(it.geoEntityId, acceptLanguage ?: "en")) }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: UUID) = visits.softDelete(currentUser.requireUserId(), id)

    @GetMapping
    fun list(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        visits.listWithNames(currentUser.requireUserId(), acceptLanguage ?: "en").map { it.episode.toResponse(it.placeName) }

    @GetMapping("/timeline")
    fun timeline(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?) =
        timeline.list(currentUser.requireUserId(), acceptLanguage ?: "en")
}

data class CreateVisitRequest(
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val stayGroupId: UUID? = null,
    val parentEpisodeId: UUID? = null,
    @field:Size(max = 2000) val notes: String? = null,
    @field:Size(max = 8) val countryGeoEntityIds: List<UUID>? = null,
    val firstVisitOnly: Boolean = false,
    val source: VisitSource? = null,
    val autoVisitReceipt: GpsAutomaticReceiptRequest? = null,
)

data class UpdateVisitRequest(
    val rowVersion: Long,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    @field:Size(max = 2000) val notes: String? = null,
    @field:Size(max = 8) val countryGeoEntityIds: List<UUID>? = null,
)

data class VisitEpisodeResponse(
    val id: UUID, val activityId: UUID, val geoEntityId: UUID, val placeName: String,
    val precision: VisitDatePrecision, val startsOn: LocalDate?, val endsOn: LocalDate?,
    val stayGroupId: UUID?, val parentEpisodeId: UUID?, val source: VisitSource, val notes: String?, val rowVersion: Long
)
private fun io.tripventory.visits.domain.VisitEpisode.toResponse(placeName: String) = VisitEpisodeResponse(
    id, activityId, geoEntityId, placeName, precision, startsOn, endsOn, stayGroupId, parentEpisodeId, source, notes, rowVersion
)
