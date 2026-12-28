package io.tripventory.motion.application

import io.tripventory.achievements.application.AchievementService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.collections.application.CollectionService
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.sights.application.AttractionAchievementService
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Resolves a typed StoryContext from authorized IDs. Client figures are never accepted. */
@Service
class MotionStoryContextService(
    private val footprint: UserFootprintService,
    private val collections: CollectionService,
    private val achievements: AchievementService,
    private val attractionAchievements: AttractionAchievementService,
    private val flights: FlightSelectionService,
    private val trips: RoadTripService,
    private val countries: CountryCatalogService,
    private val jdbc: JdbcTemplate,
) {
    @Transactional(readOnly = true)
    fun resolve(ownerId: UUID, kindName: String?, ref: String?, year: Int?): StoryContext {
        if (kindName.isNullOrBlank()) {
            return if (year == null) StoryContext(StoryContextKind.LIFETIME)
            else StoryContext(StoryContextKind.YEAR, year)
        }
        val kind = runCatching { StoryContextKind.valueOf(kindName.uppercase()) }.getOrNull()
            ?: missing()
        if (kind == StoryContextKind.EDITORIAL_TOPIC) missing()
        val context = StoryContext(kind, year = year, ref = ref)
        authorize(ownerId, context)
        return context
    }

    private fun authorize(ownerId: UUID, context: StoryContext) {
        when (context.kind) {
            StoryContextKind.LIFETIME -> Unit
            StoryContextKind.YEAR -> {
                val year = context.year ?: missing()
                require(year in 1900..2200) { "Year must be between 1900 and 2200" }
            }
            StoryContextKind.COLLECTED_ENTITY -> {
                val id = uuid(context.ref)
                if (id !in footprint.visitedEntityIds(ownerId)) missing()
            }
            StoryContextKind.SET_PROGRESS -> authorizeSet(ownerId, context.ref)
            StoryContextKind.CONFIRMED_EXPERIENCE -> authorizeExperience(ownerId, context.ref)
            StoryContextKind.TROPHY -> {
                val familyId = context.ref ?: missing()
                val family = achievements.achievements(ownerId).families.firstOrNull { it.familyId == familyId } ?: missing()
                if (family.tiers.none { it.unlocked }) missing()
            }
            StoryContextKind.RECORD -> {
                if (context.ref != "personal") missing()
            }
            StoryContextKind.SELECTED_ACTIVITIES -> authorizeActivity(ownerId, context.ref)
            StoryContextKind.IMPORT_RESULT -> {
                val batchId = uuid(context.ref)
                val owned = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM csv_import_batch WHERE id = ? AND user_id = ? AND status = 'COMMITTED'",
                    Int::class.java, batchId, ownerId,
                ) ?: 0
                if (owned != 1) missing()
            }
            StoryContextKind.EDITORIAL_TOPIC -> missing()
        }
    }

    private fun authorizeSet(ownerId: UUID, ref: String?) {
        val value = ref ?: missing()
        val asUuid = runCatching { UUID.fromString(value) }.getOrNull()
        if (asUuid != null) {
            if (collections.getOne(ownerId, asUuid).visitedCount <= 0) missing()
            return
        }
        val family = achievements.achievements(ownerId).families.firstOrNull { it.familyId == value }
        if (family != null) {
            if ((family.collected ?: 0) <= 0) missing()
            return
        }
        when {
            value == "countries" -> if (countries.progress(ownerId, null).visitedCount <= 0) missing()
            value == "unesco-heritage" || value == "unesco-sights" || value.startsWith("airports-") ->
                if (footprint.visitedEntityIds(ownerId).isEmpty()) missing()
            else -> missing()
        }
    }

    private fun authorizeExperience(ownerId: UUID, ref: String?) {
        val confirmationId = uuid(ref)
        val row = jdbc.query(
            """SELECT parent_geo_entity_id, slug FROM attraction_achievement_confirmation
               WHERE id = ? AND user_id = ? AND revoked_at IS NULL""",
            { rs, _ -> rs.getObject("parent_geo_entity_id", UUID::class.java) to rs.getString("slug") },
            confirmationId, ownerId,
        ).firstOrNull() ?: missing()
        val item = attractionAchievements.list(ownerId, row.first, "en").firstOrNull { it.slug == row.second } ?: missing()
        if (item.confirmation == null || item.archived) missing()
    }

    private fun authorizeActivity(ownerId: UUID, ref: String?) {
        val value = ref ?: missing()
        if (periodRef.matches(value)) {
            val from = value.substringBefore('_')
            val to = value.substringAfter('_')
            if (from > to) missing()
            return
        }
        val id = uuid(value)
        val flight = runCatching { flights.get(ownerId, id) }.getOrNull()
        if (flight != null) {
            if (flight.status != FlightStatus.COMPLETED && flight.status != FlightStatus.DIVERTED) missing()
            return
        }
        val trip = runCatching { trips.get(ownerId, id, includePoints = false) }.getOrNull() ?: missing()
        if (trip.status != "COMPLETED") missing()
    }

    private fun uuid(raw: String?): UUID =
        runCatching { UUID.fromString(raw) }.getOrElse { missing() }

    private fun missing(): Nothing = throw NotFoundException("Motion story was not found")

    private companion object {
        val periodRef = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{4}-\\d{2}-\\d{2}")
    }
}
