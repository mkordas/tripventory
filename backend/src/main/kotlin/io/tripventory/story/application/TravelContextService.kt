package io.tripventory.story.application

import io.tripventory.common.NotFoundException
import io.tripventory.common.regionalFlagEmoji
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.InferredBaseDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelContextDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import io.tripventory.shared.domain.story.BaseInferencePolicy
import io.tripventory.shared.domain.story.BirthContext
import io.tripventory.shared.domain.story.InferredBaseResult
import io.tripventory.shared.domain.story.RejectedBaseGuess
import io.tripventory.shared.domain.story.SavedTravelBase
import io.tripventory.shared.domain.story.TripStartObservation
import kotlinx.datetime.LocalDate as KxLocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Private Travel Context (OD-60): optional birth year/date and current/historical travel bases.
 * - Never logs birth dates or bases.
 * - Never credits any country or city as visited.
 * - Never sends raw birth date to an external LLM.
 */
@Service
class TravelContextService(private val jdbc: JdbcTemplate) : StoryTravelContextPort, StoryBaseAcceptancePort {

    @Transactional(readOnly = true)
    fun get(userId: UUID): TravelContextDto {
        val birth = loadBirthContext(userId)
        val bases = loadBaseDtos(userId)
        val suggested = inferBases(userId, emptyList()).map { it.toDto() }
        return TravelContextDto(
            birthYear = birth.birthYear ?: birth.birthDate?.year,
            birthDate = birth.birthDate?.toString(),
            bases = bases,
            suggestedBases = suggested
        )
    }

    @Transactional
    fun updateBirth(userId: UUID, request: UpdateTravelContextRequestDto): TravelContextDto {
        if (request.clearBirth) {
            jdbc.update("DELETE FROM user_travel_context WHERE user_id = ?", userId)
            return get(userId)
        }
        val birthDate = request.birthDate?.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
        val birthYear = birthDate?.year ?: request.birthYear
        require(birthYear == null || birthYear in 1900..LocalDate.now(ZoneOffset.UTC).year) { "Choose a realistic birth year" }
        jdbc.update(
            """INSERT INTO user_travel_context(user_id, birth_year, birth_date, updated_at)
               VALUES (?, ?, ?, now())
               ON CONFLICT (user_id) DO UPDATE SET birth_year = EXCLUDED.birth_year,
                   birth_date = EXCLUDED.birth_date, updated_at = now()""".trimIndent(),
            userId, birthYear, birthDate
        )
        return get(userId)
    }

    @Transactional
    fun upsertBase(userId: UUID, dto: TravelBaseDto): TravelContextDto {
        val entityId = UUID.fromString(dto.geoEntityId)
        val entityInfo = jdbc.query(
            """SELECT e.canonical_name, e.entity_type,
                      (SELECT t.iso_3166_1_alpha2 FROM territorial_unit_detail t WHERE t.geo_entity_id = e.id) AS own_code,
                      (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r
                         JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                        WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha2 IS NOT NULL
                        ORDER BY r.parent_geo_entity_id LIMIT 1) AS parent_code
                 FROM geo_entity e
                WHERE e.id = ? AND e.entity_type IN ('CITY','TERRITORIAL_UNIT') AND e.canonical_entity_id IS NULL""".trimIndent(),
            { rs, _ ->
                Triple(rs.getString("canonical_name"), rs.getString("entity_type"), rs.getString("own_code") ?: rs.getString("parent_code"))
            }, entityId
        ).firstOrNull() ?: throw IllegalArgumentException("Choose a valid city or country as your travel base")

        val startsOn = dto.startsOn?.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
        val endsOn = dto.endsOn?.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
        require(startsOn == null || endsOn == null || !startsOn.isAfter(endsOn)) { "Base start date must not be after end date" }
        val suppliedId = dto.id?.takeIf { it.isNotBlank() }?.let(UUID::fromString)
        if (suppliedId != null) {
            val existingOwner = jdbc.query(
                "SELECT user_id FROM user_travel_base WHERE id = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, suppliedId
            ).firstOrNull()
            if (existingOwner != null && existingOwner != userId) {
                throw NotFoundException("Travel base was not found")
            }
        }
        val baseId = suppliedId ?: UUID.randomUUID()
        if (dto.isCurrent) {
            jdbc.update("UPDATE user_travel_base SET is_current = FALSE, updated_at = now() WHERE user_id = ? AND id <> ?", userId, baseId)
        }
        val updated = jdbc.update(
            """INSERT INTO user_travel_base(
                 id, user_id, geo_entity_id, label, entity_type, country_code, is_current,
                 starts_on, ends_on, start_precision, end_precision, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
               ON CONFLICT (id) DO UPDATE SET
                 geo_entity_id = EXCLUDED.geo_entity_id, label = EXCLUDED.label, entity_type = EXCLUDED.entity_type,
                 country_code = EXCLUDED.country_code, is_current = EXCLUDED.is_current,
                 starts_on = EXCLUDED.starts_on, ends_on = EXCLUDED.ends_on,
                 start_precision = EXCLUDED.start_precision, end_precision = EXCLUDED.end_precision,
                 updated_at = now()
               WHERE user_travel_base.user_id = EXCLUDED.user_id""".trimIndent(),
            baseId, userId, entityId, entityInfo.first.take(200), entityInfo.second, entityInfo.third,
            dto.isCurrent, startsOn, endsOn,
            dto.startPrecision.uppercase().takeIf { it in VALID_BASE_PRECISIONS } ?: "UNKNOWN",
            dto.endPrecision.uppercase().takeIf { it in VALID_BASE_PRECISIONS } ?: "UNKNOWN"
        )
        if (updated == 0) {
            throw NotFoundException("Travel base was not found")
        }
        return get(userId)
    }

    @Transactional
    fun deleteBase(userId: UUID, baseId: UUID): TravelContextDto {
        jdbc.update("DELETE FROM user_travel_base WHERE user_id = ? AND id = ?", userId, baseId)
        return get(userId)
    }

    @Transactional
    override fun acceptInferredBase(userId: UUID, geoEntityId: UUID, periodStartYear: Int?, periodEndYear: Int?) {
        val startsOn = periodStartYear?.let { LocalDate.of(it, 1, 1) }
        val endsOn = periodEndYear?.let { LocalDate.of(it, 12, 31) }
        val hasCurrent = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM user_travel_base WHERE user_id = ? AND is_current = TRUE)",
            Boolean::class.java, userId
        ) ?: false
        upsertBase(
            userId,
            TravelBaseDto(
                geoEntityId = geoEntityId.toString(),
                label = "",
                isCurrent = !hasCurrent && endsOn == null,
                startsOn = startsOn?.toString(),
                endsOn = endsOn?.toString(),
                startPrecision = if (startsOn != null) "YEAR" else "UNKNOWN",
                endPrecision = if (endsOn != null) "YEAR" else "UNKNOWN"
            )
        )
    }

    @Transactional
    fun dismissInferredBase(userId: UUID, request: DismissInferredBaseRequestDto): TravelContextDto {
        jdbc.update(
            """INSERT INTO user_rejected_base_inference(user_id, geo_entity_id, period_start_year, period_end_year, trip_count_at_rejection)
               VALUES (?, ?, ?, ?, ?)""".trimIndent(),
            userId, UUID.fromString(request.geoEntityId), request.periodStartYear, request.periodEndYear, request.tripCount
        )
        return get(userId)
    }

    @Transactional(readOnly = true)
    override fun loadBirthContext(userId: UUID): BirthContext = jdbc.query(
        "SELECT birth_year, birth_date FROM user_travel_context WHERE user_id = ?",
        { rs, _ ->
            val yr = rs.getObject("birth_year")?.let { (it as Number).toInt() }
            val dt = rs.getDate("birth_date")?.toLocalDate()?.let { KxLocalDate(it.year, it.monthValue, it.dayOfMonth) }
            BirthContext(birthYear = if (dt != null) null else yr, birthDate = dt)
        }, userId
    ).firstOrNull() ?: BirthContext()

    @Transactional(readOnly = true)
    override fun loadSavedBases(userId: UUID): List<SavedTravelBase> = loadBaseDtos(userId).map {
        SavedTravelBase(
            geoEntityId = it.geoEntityId,
            label = it.label,
            entityType = it.entityType,
            countryCode = it.countryCode,
            flagEmoji = it.flagEmoji,
            isCurrent = it.isCurrent,
            startYear = it.startsOn?.take(4)?.toIntOrNull(),
            endYear = it.endsOn?.take(4)?.toIntOrNull()
        )
    }

    @Transactional(readOnly = true)
    override fun loadTripStartObservations(userId: UUID): List<TripStartObservation> = jdbc.query(
        """SELECT j.id AS journey_id, j.origin_geo_entity_id, j.origin_raw_label, j.origin_source,
                  j.starts_on, g.entity_type,
                  COALESCE(
                    (SELECT t.iso_3166_1_alpha2 FROM territorial_unit_detail t WHERE t.geo_entity_id = g.id),
                    (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r
                       JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                      WHERE r.child_geo_entity_id = g.id AND t.iso_3166_1_alpha2 IS NOT NULL
                      ORDER BY r.parent_geo_entity_id LIMIT 1)
                  ) AS country_code,
                  COALESCE(
                    CASE WHEN g.entity_type = 'TERRITORIAL_UNIT' THEN g.id END,
                    (SELECT p.id FROM geo_entity_relationship r
                       JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                      WHERE r.child_geo_entity_id = g.id AND p.entity_type = 'TERRITORIAL_UNIT'
                      ORDER BY r.parent_geo_entity_id LIMIT 1)
                  ) AS country_id,
                  COALESCE(
                    CASE WHEN g.entity_type = 'TERRITORIAL_UNIT' THEN g.canonical_name END,
                    (SELECT p.canonical_name FROM geo_entity_relationship r
                       JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                      WHERE r.child_geo_entity_id = g.id AND p.entity_type = 'TERRITORIAL_UNIT'
                      ORDER BY r.parent_geo_entity_id LIMIT 1)
                  ) AS country_name
             FROM travel_journey j
             JOIN activity a ON a.id = j.activity_id AND a.user_id = j.user_id
             JOIN geo_entity g ON g.id = j.origin_geo_entity_id
            WHERE j.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
              AND j.origin_source IN ('EXPLICIT','NARRATIVE')""".trimIndent(),
        { rs, _ ->
            val code = rs.getString("country_code")
            TripStartObservation(
                journeyId = rs.getObject("journey_id", UUID::class.java).toString(),
                geoEntityId = rs.getObject("origin_geo_entity_id", UUID::class.java).toString(),
                label = rs.getString("origin_raw_label") ?: rs.getString("country_name").orEmpty(),
                entityType = rs.getString("entity_type"),
                countryGeoEntityId = rs.getObject("country_id", UUID::class.java)?.toString(),
                countryLabel = rs.getString("country_name"),
                countryCode = code,
                flagEmoji = regionalFlagEmoji(code),
                year = rs.getDate("starts_on")?.toLocalDate()?.year,
                originSource = rs.getString("origin_source")
            )
        }, userId
    )

    @Transactional(readOnly = true)
    override fun inferBases(userId: UUID, storyObservations: List<TripStartObservation>): List<InferredBaseResult> {
        val persisted = loadTripStartObservations(userId)
        val rejected = jdbc.query(
            "SELECT geo_entity_id, period_start_year, period_end_year, trip_count_at_rejection FROM user_rejected_base_inference WHERE user_id = ?",
            { rs, _ ->
                RejectedBaseGuess(
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                    periodStartYear = rs.getObject("period_start_year")?.let { (it as Number).toInt() },
                    periodEndYear = rs.getObject("period_end_year")?.let { (it as Number).toInt() },
                    tripCountAtRejection = rs.getInt("trip_count_at_rejection")
                )
            }, userId
        )
        return BaseInferencePolicy.inferBases(persisted + storyObservations, rejected)
    }

    private fun loadBaseDtos(userId: UUID): List<TravelBaseDto> = jdbc.query(
        """SELECT id, geo_entity_id, label, entity_type, country_code, is_current, starts_on, ends_on, start_precision, end_precision
             FROM user_travel_base WHERE user_id = ?
            ORDER BY is_current DESC, starts_on DESC NULLS LAST, created_at DESC""".trimIndent(),
        { rs, _ ->
            val code = rs.getString("country_code")
            TravelBaseDto(
                id = rs.getObject("id", UUID::class.java).toString(),
                geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                label = rs.getString("label"),
                entityType = rs.getString("entity_type"),
                countryCode = code,
                flagEmoji = regionalFlagEmoji(code),
                isCurrent = rs.getBoolean("is_current"),
                startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                startPrecision = rs.getString("start_precision"),
                endPrecision = rs.getString("end_precision")
            )
        }, userId
    )

    private fun InferredBaseResult.toDto() = InferredBaseDto(
        geoEntityId = geoEntityId,
        label = label,
        entityType = entityType,
        countryCode = countryCode,
        flagEmoji = flagEmoji,
        periodStartYear = periodStartYear,
        periodEndYear = periodEndYear,
        tripCount = tripCount,
        reason = reason
    )

    companion object {
        private val VALID_BASE_PRECISIONS = setOf("EXACT_DAY", "MONTH", "YEAR", "UNKNOWN")
    }
}
