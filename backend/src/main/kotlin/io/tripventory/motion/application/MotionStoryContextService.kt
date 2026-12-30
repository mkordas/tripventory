package io.tripventory.motion.application

import io.tripventory.achievements.application.AchievementService
import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.collections.application.CollectionService
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.sights.application.AttractionAchievementService
import io.tripventory.shared.domain.motion.*
import io.tripventory.timeline.application.LogbookService
import io.tripventory.motion.infrastructure.jdbc.JdbcMotionFlightFacts
import java.time.LocalDate
import kotlin.math.roundToLong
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
    private val flights: FlightActivityRepository,
    private val trips: RoadTripService,
    private val countries: CountryCatalogService,
    private val logbook: LogbookService,
    private val flightFacts: JdbcMotionFlightFacts,
    private val jdbc: JdbcTemplate,
) {
    @Transactional(readOnly = true)
    fun resolve(kindName: String?, ref: String?, year: Int?): StoryContext {
        if (kindName.isNullOrBlank()) {
            if (ref != null) missing()
            return if (year == null) StoryContext(StoryContextKind.LIFETIME)
            else StoryContext(StoryContextKind.YEAR, year)
        }
        val kind = runCatching { StoryContextKind.valueOf(kindName.uppercase()) }.getOrNull()
            ?: missing()
        if (kind == StoryContextKind.EDITORIAL_TOPIC) missing()
        if (kind.needsYear != (year != null) || kind.needsRef != (ref != null)) missing()
        if (ref != null && !MotionLimits.refPattern.matches(ref)) missing()
        return StoryContext(kind, year = year, ref = ref)
    }

    /** Only the authorized selection is included. Never substitute unrelated lifetime data. */
    fun selected(ownerId: UUID, context: StoryContext, locale: String, version: String): MotionFactSnapshot {
        val ref = context.ref ?: missing()
        val facts = mutableListOf<MotionFact>()
        fun add(metric: String, n: Long, of: Long? = null, distance: Boolean = false) {
            if (n <= 0) missing()
            val value = if (distance) MotionFactValue.Measure(n, "km") else MotionFactValue.Count(n, of)
            facts += MotionFact(
                MotionFactIds.derive("motion-selected-v1", "${context.kind}/$ref/$metric/$n/$of"),
                when {
                    distance -> MotionFactKind.DISTANCE
                    of != null -> MotionFactKind.SET_PROGRESS
                    else -> MotionFactKind.COUNT
                },
                MotionFactScope(MotionFactScopeKind.CURRENT),
                if (distance) MotionFactPrecision.APPROXIMATE else MotionFactPrecision.EXACT,
                value, "motion.method.$metric", MotionFactProvenance(MotionFactSource.DERIVED_READ_TIME, version),
                "motion.fact.$metric",
            )
        }
        when (context.kind) {
            StoryContextKind.COLLECTED_ENTITY -> {
                if (uuid(ref) !in footprint.visitedEntityIds(ownerId)) missing()
                add("selectedPlaces", 1)
            }
            StoryContextKind.CONFIRMED_EXPERIENCE -> {
                authorizeExperience(ownerId, ref)
                add("selectedExperiences", 1)
            }
            StoryContextKind.SET_PROGRESS -> {
                val id = runCatching { UUID.fromString(ref) }.getOrNull()
                when {
                    id != null -> {
                        val set = collections.getOne(ownerId, id)
                        add("currentWorldSet", set.visitedCount.toLong(), set.memberCount.toLong())
                    }
                    ref == "countries" -> {
                        val progress = countries.progress(ownerId, null)
                        val included = progress.categoryProgress.filter { it.included }.map { it.code }.toSet()
                        add("currentWorldSet", progress.visitedCount.toLong(), progress.countries.count { it.counts(included) }.toLong())
                    }
                    else -> {
                        val family = achievements.achievements(ownerId).families.firstOrNull { it.familyId == ref && it.resolved } ?: missing()
                        add("currentWorldSet", family.collected?.toLong() ?: missing(), family.total?.toLong() ?: missing())
                    }
                }
            }
            StoryContextKind.TROPHY -> {
                val family = achievements.achievements(ownerId).families.firstOrNull { it.familyId == ref && it.resolved } ?: missing()
                add("currentResolvedTrophies", family.tiers.count { it.unlocked }.toLong())
            }
            StoryContextKind.RECORD -> {
                if (ref != "personal") missing()
                val longest = flightFacts.timedFlownSegments(ownerId, null).mapNotNull { it.distanceKm }.maxOrNull() ?: missing()
                add("longestTimedFlight", longest.roundToLong(), distance = true)
            }
            StoryContextKind.SELECTED_ACTIVITIES -> {
                if (periodRef.matches(ref)) {
                    val start = runCatching { LocalDate.parse(ref.substringBefore('_')) }.getOrNull() ?: missing()
                    val end = runCatching { LocalDate.parse(ref.substringAfter('_')) }.getOrNull() ?: missing()
                    if (start > end) missing()
                    val count = logbook.countInRange(ownerId, start, end)
                    if (count < 2) missing()
                    add("selectedActivities", count)
                } else {
                    val id = uuid(ref)
                    val flight = flights.findByIdForUser(ownerId, id)
                    if (flight != null) {
                        if (flight.status != FlightStatus.COMPLETED && flight.status != FlightStatus.DIVERTED) missing()
                        add("selectedFlights", 1)
                    } else {
                        if (trips.get(ownerId, id, includePoints = false).status != "COMPLETED") missing()
                        add("selectedTrips", 1)
                    }
                }
            }
            StoryContextKind.IMPORT_RESULT -> {
                val count = jdbc.queryForObject(
                    """SELECT COUNT(DISTINCT r.committed_activity_id) FROM csv_import_batch b
                       JOIN csv_import_row r ON r.batch_id = b.id AND r.row_state = 'COMMITTED'
                       JOIN activity a ON a.id = r.committed_activity_id AND a.user_id = b.user_id
                       JOIN flight_activity f ON f.activity_id = a.id AND f.user_id = a.user_id
                       WHERE b.id = ? AND b.user_id = ? AND b.status IN ('COMMITTED', 'PARTIALLY_COMMITTED')
                         AND a.deleted_at IS NULL AND a.status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED')
                         AND f.flight_status IN ('COMPLETED', 'DIVERTED')""",
                    Long::class.java, uuid(ref), ownerId,
                ) ?: missing()
                add("importedFlights", count)
            }
            else -> missing()
        }
        val snapshot = MotionFactSnapshot(
            purpose = MotionPurpose.PERSONAL_PRIVATE, locale = locale, privacy = MotionPrivacyPolicy(), facts = facts,
        )
        if (MotionFactValidator.validate(snapshot).isNotEmpty()) missing()
        return snapshot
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

    private fun uuid(raw: String?): UUID =
        runCatching { UUID.fromString(raw) }.getOrElse { missing() }

    private fun missing(): Nothing = throw NotFoundException("Motion story was not found")

    private companion object {
        val periodRef = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{4}-\\d{2}-\\d{2}")
    }
}
