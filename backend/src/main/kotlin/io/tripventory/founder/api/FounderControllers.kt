package io.tripventory.founder.api

import io.tripventory.common.NotFoundException
import io.tripventory.founder.application.FounderAccess
import io.tripventory.founder.application.FounderPackService
import io.tripventory.founder.application.FounderPublicService
import io.tripventory.founder.application.FounderStudioService
import io.tripventory.founder.application.FounderTravellerService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.AcceptFounderPackTextRequestDto
import io.tripventory.shared.api.CheckFounderFactRequestDto
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderCompareDto
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderMarkedPlacesDto
import io.tripventory.shared.api.FounderPackDto
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderProgressDto
import io.tripventory.shared.api.FounderSaveAllResultDto
import io.tripventory.shared.api.FounderStudioDto
import io.tripventory.shared.api.FounderStudioPlaceDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderViewerPreferenceDto
import io.tripventory.shared.api.FounderTransitionRequestDto
import io.tripventory.shared.api.RevokeFounderFactRequestDto
import io.tripventory.shared.api.SaveFounderCollectionRequestDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SaveFounderStopsRequestDto
import io.tripventory.shared.api.SetFounderMarkRequestDto
import io.tripventory.shared.api.SetFounderMetricRequestDto
import io.tripventory.shared.api.TravelPlanDto
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Anonymous, published content only. `no-cache` makes every reader revalidate, so a withdrawal shows at once. */
@RestController
@RequestMapping("/api/v1/public/web/founder")
class FounderPublicController(private val founder: FounderPublicService) {
    @GetMapping
    fun profile(@RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderProfileDto> =
        open(founder.profile(lang) ?: throw NotFoundException("This profile is not available."))

    @GetMapping("/marks")
    fun marks(): ResponseEntity<FounderMarkedPlacesDto> = open(founder.markedPlaces())

    @GetMapping("/places/{id}")
    fun place(@PathVariable id: UUID, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderPlaceDto> = open(founder.place(id, lang))

    @GetMapping("/collections/{slug}")
    fun collection(@PathVariable slug: String, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderGuideDto> =
        open(founder.guide(FounderSubjectKind.COLLECTION, slug, lang))

    @GetMapping("/journeys/{slug}")
    fun journey(@PathVariable slug: String, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderGuideDto> =
        open(founder.guide(FounderSubjectKind.JOURNEY, slug, lang))

    @GetMapping("/stories/{slug}")
    fun story(@PathVariable slug: String, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderGuideDto> =
        open(founder.guide(FounderSubjectKind.STORY, slug, lang))

    private fun <T : Any> open(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(body)
}

/** The signed-in traveller's own actions. Nothing here may be stored by a shared cache. */
@RestController
@RequestMapping("/api/v1")
class FounderTravellerController(
    private val currentUser: CurrentUserProvider,
    private val founder: FounderPublicService,
    private val traveller: FounderTravellerService,
) {
    @GetMapping("/founder/compare")
    fun compare(@RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderCompareDto> =
        private(founder.compare(currentUser.requireUserId(), lang))

    @GetMapping("/founder/preference")
    fun preference(): ResponseEntity<FounderViewerPreferenceDto> = private(traveller.preference(currentUser.requireUserId()))

    @PutMapping("/founder/preference")
    fun savePreference(@RequestBody request: FounderViewerPreferenceDto): ResponseEntity<FounderViewerPreferenceDto> =
        private(traveller.savePreference(currentUser.requireUserId(), request))

    @GetMapping("/founder/collections/{slug}/progress")
    fun progress(@PathVariable slug: String, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderProgressDto> =
        private(founder.progress(currentUser.requireUserId(), slug, lang))

    @PostMapping("/founder/collections/{slug}/save-all")
    fun saveAll(@PathVariable slug: String, @RequestBody(required = false) request: SaveFounderCollectionRequestDto?): ResponseEntity<FounderSaveAllResultDto> =
        private(traveller.saveAll(currentUser.requireUserId(), slug, request ?: SaveFounderCollectionRequestDto()))

    @PostMapping("/founder/journeys/{slug}/copy")
    fun copy(@PathVariable slug: String, @RequestBody request: CopyFounderJourneyRequestDto): ResponseEntity<TravelPlanDto> =
        private(traveller.copyJourney(currentUser.requireUserId(), slug, request))

    @GetMapping("/travel-plans")
    fun plans(@RequestParam(defaultValue = "en") lang: String): ResponseEntity<List<TravelPlanDto>> =
        private(traveller.plans(currentUser.requireUserId(), lang))

    @DeleteMapping("/travel-plans/{id}")
    fun deletePlan(@PathVariable id: UUID): ResponseEntity<Void> {
        traveller.deletePlan(currentUser.requireUserId(), id)
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
    }
}

/** Founder only. The service checks the server-side account binding before any read or write. */
@RestController
@RequestMapping("/api/v1/founder/studio")
class FounderStudioController(private val access: FounderAccess, private val studio: FounderStudioService, private val packs: FounderPackService) {
    /** True for the founder and for an invited draft editor, false for everyone else. It reveals nothing about the founder's account. */
    @GetMapping("/access")
    fun access(): ResponseEntity<Boolean> = private(access.isFounder() || access.isEditor())

    @GetMapping
    fun overview(@RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderStudioDto> = private(studio.overview(lang))

    @PostMapping("/starter")
    fun starter(): ResponseEntity<FounderSubjectDto> = private(studio.importStarter())

    @GetMapping("/pack")
    fun pack(): ResponseEntity<FounderPackDto> = private(packs.pack())

    @PostMapping("/pack/{item}/{locale}")
    fun acceptPack(@PathVariable item: String, @PathVariable locale: String, @RequestBody request: AcceptFounderPackTextRequestDto): ResponseEntity<FounderSubjectDto> =
        private(packs.accept(item, locale, request))

    @PutMapping("/metrics")
    fun metric(@RequestBody request: SetFounderMetricRequestDto, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderStudioDto> {
        studio.setMetric(request)
        return private(studio.overview(lang))
    }

    @GetMapping("/places/{id}")
    fun place(@PathVariable id: UUID, @RequestParam(defaultValue = "en") lang: String): ResponseEntity<FounderStudioPlaceDto> = private(studio.place(id, lang))

    @PutMapping("/places/{id}/marks")
    fun mark(@PathVariable id: UUID, @RequestBody request: SetFounderMarkRequestDto, @RequestParam(defaultValue = "en") lang: String) =
        private(studio.setMark(id, request, lang))

    @PostMapping("/places/{id}/facts")
    fun fact(@PathVariable id: UUID, @RequestBody request: CheckFounderFactRequestDto, @RequestParam(defaultValue = "en") lang: String) =
        private(studio.checkFact(id, request, lang))

    @PostMapping("/facts/{id}/revoke")
    fun revokeFact(@PathVariable id: UUID, @RequestBody request: RevokeFounderFactRequestDto): ResponseEntity<Void> {
        studio.revokeFact(id, request.reason)
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
    }

    @PostMapping("/subjects")
    fun create(@RequestBody request: CreateFounderSubjectRequestDto): ResponseEntity<FounderSubjectDto> = private(studio.create(request))

    @PutMapping("/subjects/{id}/draft")
    fun saveDraft(@PathVariable id: UUID, @RequestBody request: SaveFounderDraftRequestDto): ResponseEntity<FounderSubjectDto> =
        private(studio.saveDraft(id, request))

    @PutMapping("/subjects/{id}/stops")
    fun saveStops(@PathVariable id: UUID, @RequestBody request: SaveFounderStopsRequestDto): ResponseEntity<FounderSubjectDto> =
        private(studio.saveStops(id, request))

    @PutMapping("/subjects/{id}/featured")
    fun feature(@PathVariable id: UUID, @RequestParam featured: Boolean): ResponseEntity<FounderStudioDto> = private(studio.feature(id, featured))

    @PostMapping("/subjects/{id}/withdraw")
    fun withdraw(@PathVariable id: UUID): ResponseEntity<FounderSubjectDto> = private(studio.withdraw(id))

    @PostMapping("/revisions/{id}/approve")
    fun approve(@PathVariable id: UUID, @RequestBody request: FounderTransitionRequestDto): ResponseEntity<FounderSubjectDto> =
        private(studio.approve(id, request))

    @PostMapping("/revisions/{id}/publish")
    fun publish(@PathVariable id: UUID, @RequestBody request: FounderTransitionRequestDto): ResponseEntity<FounderSubjectDto> =
        private(studio.publish(id, request))

    @DeleteMapping("/revisions/{id}")
    fun discard(@PathVariable id: UUID, @RequestParam expectedRowVersion: Long): ResponseEntity<FounderSubjectDto> =
        private(studio.discardDraft(id, expectedRowVersion))
}

private fun <T : Any> private(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).body(body)
