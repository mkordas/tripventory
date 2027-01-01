package io.tripventory.founder.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.explore.application.ExploreService
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.founder.infrastructure.jdbc.JdbcFounderRepository
import io.tripventory.founder.infrastructure.jdbc.StoredPlan
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.FounderSaveAllResultDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.TravelPlanDto
import io.tripventory.shared.api.TravelPlanStopDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

/** What a traveller takes from published founder content. It never touches visits, trips or achievements. */
@Service
class FounderTravellerService(
    private val public: FounderPublicService,
    private val explore: ExploreService,
    private val repository: JdbcFounderRepository,
    private val entities: UserFootprintRepository,
    private val timelineLock: UserTimelineLock,
) {
    /** Adds missing places to the existing wishlist. Visited and already saved places stay as they are. */
    @Transactional
    fun saveAll(viewer: UUID, slug: String): FounderSaveAllResultDto {
        val members = public.guide(FounderSubjectKind.COLLECTION, slug, "en").stops
        // The wishlist holds attractions; airports and cities in a collection are reported, not dropped silently.
        val eligible = members.filter { it.entityType == "ATTRACTION" }.map { it.geoEntityId }
        timelineLock.lock(viewer)
        val states = explore.state(viewer).places.associateBy { it.geoEntityId }
        val open = eligible.filter { id -> states[id]?.let { it.status == ExplorePlaceStatus.GHOST } ?: true }
        open.forEach {
            explore.mutate(viewer, UUID.fromString(it),
                WantMutationDto(UUID.randomUUID().toString(), states[it]?.intentRevision ?: UNTOUCHED, WantAction.SET))
        }
        return FounderSaveAllResultDto(open.size, alreadySaved = eligible.size - open.size, unavailable = members.size - eligible.size)
    }

    /** One request ID makes one plan. Days are local calendar days, so a clock change cannot move them. */
    @Transactional
    fun copyJourney(viewer: UUID, slug: String, request: CopyFounderJourneyRequestDto): TravelPlanDto {
        val requestId = UUID.fromString(request.requestId)
        val startsOn = LocalDate.parse(request.startsOn)
        val positions = request.positions.toSortedSet()
        require(positions.isNotEmpty() && positions.size == request.positions.size) { "Choose at least one stop, each of them once." }
        timelineLock.lock(viewer)
        val digest = digest("$slug|$startsOn|${positions.joinToString(",")}")
        // Checked first, so a retry still succeeds after the journey is withdrawn.
        repository.planByRequest(viewer, requestId)?.let {
            if (it.digest != digest) throw ConflictException("This request was already used for another plan.")
            return dtos(listOf(it)).single()
        }
        if (repository.plans(viewer).size >= MAX_PLANS) throw ConflictException("Remove an older plan before you add another.")
        val journey = public.guide(FounderSubjectKind.JOURNEY, slug, "en")
        val chosen = journey.stops.filter { it.position in positions }
        if (chosen.size != positions.size) throw NotFoundException("This journey changed. Open it again to choose stops.")
        val firstDay = chosen.minOf { it.day ?: 1 }
        val plan = StoredPlan(UUID.randomUUID(), journey.title, startsOn, digest)
        repository.insertPlan(viewer, requestId, plan, chosen.map {
            UUID.fromString(it.geoEntityId) to startsOn.plusDays(((it.day ?: 1) - firstDay).toLong())
        })
        return dtos(listOf(plan)).single()
    }

    @Transactional(readOnly = true)
    fun plans(viewer: UUID, locale: String): List<TravelPlanDto> = dtos(repository.plans(viewer), locale)

    @Transactional
    fun deletePlan(viewer: UUID, id: UUID) {
        if (!repository.deletePlan(viewer, id)) throw NotFoundException("This plan was not found.")
    }

    private fun dtos(plans: List<StoredPlan>, locale: String = "en"): List<TravelPlanDto> {
        val stops = repository.planStops(plans.map { it.id })
        val names = entities.describeEntities(stops.values.flatten().mapTo(hashSetOf()) { it.first.toString() }, locale)
        return plans.map { plan ->
            TravelPlanDto(plan.id.toString(), plan.title, plan.startsOn.toString(), stops[plan.id].orEmpty().mapNotNull { (place, day) ->
                names[place.toString()]?.let { TravelPlanStopDto(it.entityId, it.entityType, it.name, day.toString()) }
            })
        }
    }

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_PLANS = 200
        /** Intent revision of a place the traveller has never saved. */
        const val UNTOUCHED = "0"
    }
}
