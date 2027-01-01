package io.tripventory.founder.infrastructure.jdbc

import io.tripventory.common.ConflictException
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderPointDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

enum class RevisionState { DRAFT, APPROVED, SCHEDULED, PUBLISHED, SUPERSEDED, WITHDRAWN }

data class FounderSubject(
    val id: UUID, val kind: FounderSubjectKind, val geoEntityId: UUID?, val slug: String?, val completedOn: LocalDate?,
)

data class FounderRevision(
    val id: UUID, val subjectId: UUID, val locale: String, val revision: Int, val state: RevisionState, val rowVersion: Long,
    val translatedFrom: UUID?, val releaseOn: LocalDate?, val publishedOn: LocalDate?, val texts: List<FounderTextDto> = emptyList(),
) {
    fun isLive(today: LocalDate): Boolean =
        state == RevisionState.PUBLISHED || (state == RevisionState.SCHEDULED && releaseOn != null && releaseOn <= today)
}

data class FounderStop(val position: Int, val geoEntityId: UUID, val day: Int?)
data class FounderMark(val geoEntityId: UUID, val kind: FounderMarkKind, val month: LocalDate?)
data class FounderFact(val id: UUID, val geoEntityId: UUID, val fact: FounderFactDto)
data class FounderEntity(val id: UUID, val entityType: String, val active: Boolean)
data class FounderLook(val point: FounderPointDto?, val artKey: String?, val categoryCode: String?)
data class StoredPlan(val id: UUID, val title: String, val startsOn: LocalDate, val digest: String)

@Repository
class JdbcFounderRepository(private val jdbc: JdbcTemplate) {
    fun subjects(owner: UUID, kinds: Collection<FounderSubjectKind> = FounderSubjectKind.entries): List<FounderSubject> = jdbc.query(
        "SELECT * FROM founder_subject WHERE owner_user_id = ? AND kind = ANY(?::text[]) ORDER BY completed_on DESC NULLS LAST, created_at DESC, id",
        { rs, _ -> rs.subject() }, owner, kinds.map { it.name }.toTypedArray(),
    )

    fun subject(owner: UUID, id: UUID): FounderSubject? = jdbc.query(
        "SELECT * FROM founder_subject WHERE owner_user_id = ? AND id = ?", { rs, _ -> rs.subject() }, owner, id,
    ).firstOrNull()

    fun placeSubject(owner: UUID, place: UUID): FounderSubject? = jdbc.query(
        "SELECT * FROM founder_subject WHERE owner_user_id = ? AND geo_entity_id = ?", { rs, _ -> rs.subject() }, owner, place,
    ).firstOrNull()

    fun slugSubject(owner: UUID, kind: FounderSubjectKind, slug: String): FounderSubject? = jdbc.query(
        "SELECT * FROM founder_subject WHERE owner_user_id = ? AND kind = ? AND slug = ?",
        { rs, _ -> rs.subject() }, owner, kind.name, slug,
    ).firstOrNull()

    /** Returns false when the same subject already exists. */
    fun insertSubject(owner: UUID, subject: FounderSubject): Boolean = jdbc.update(
        """INSERT INTO founder_subject(id, owner_user_id, kind, geo_entity_id, slug, completed_on)
           VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""",
        subject.id, owner, subject.kind.name, subject.geoEntityId, subject.slug, subject.completedOn,
    ) == 1

    /** Newest first. [states] is never empty. */
    fun revisions(subjects: Collection<UUID>, states: Set<RevisionState>): List<FounderRevision> {
        if (subjects.isEmpty()) return emptyList()
        val rows = jdbc.query(
            "SELECT * FROM founder_revision WHERE subject_id = ANY(?) AND state = ANY(?::text[]) ORDER BY subject_id, locale, revision DESC",
            { rs, _ -> rs.revision() }, subjects.toTypedArray(), states.map { it.name }.toTypedArray(),
        )
        return withTexts(rows)
    }

    /** Takes the row lock, so two devices cannot move the same revision at once. */
    fun lockRevision(owner: UUID, id: UUID): FounderRevision? = withTexts(jdbc.query(
        """SELECT r.* FROM founder_revision r JOIN founder_subject s ON s.id = r.subject_id
           WHERE s.owner_user_id = ? AND r.id = ? FOR UPDATE OF r""",
        { rs, _ -> rs.revision() }, owner, id,
    )).firstOrNull()

    fun lockSubject(id: UUID) { jdbc.queryForList("SELECT 1 FROM founder_subject WHERE id = ? FOR UPDATE", id) }

    private fun withTexts(rows: List<FounderRevision>): List<FounderRevision> {
        if (rows.isEmpty()) return rows
        val texts = jdbc.query(
            "SELECT revision_id, field, body FROM founder_revision_text WHERE revision_id = ANY(?)",
            { rs, _ -> rs.getObject(1, UUID::class.java) to FounderTextDto(rs.getString(2), rs.getString(3)) },
            rows.map { it.id }.toTypedArray(),
        ).groupBy({ it.first }, { it.second })
        return rows.map { row -> row.copy(texts = texts[row.id].orEmpty().sortedBy { FounderTextField.valueOf(it.field).ordinal }) }
    }

    fun nextRevision(subject: UUID, locale: String): Int = jdbc.queryForObject(
        "SELECT COALESCE(max(revision), 0) + 1 FROM founder_revision WHERE subject_id = ? AND locale = ?", Int::class.java, subject, locale,
    )!!

    fun insertDraft(id: UUID, subject: UUID, locale: String, revision: Int, translatedFrom: UUID?) {
        jdbc.update(
            "INSERT INTO founder_revision(id, subject_id, locale, revision, state, translated_from) VALUES (?, ?, ?, ?, 'DRAFT', ?)",
            id, subject, locale, revision, translatedFrom,
        )
    }

    /** An edit always returns an approved text to draft. */
    fun reopenDraft(id: UUID, expectedRowVersion: Long, translatedFrom: UUID?) = requireMoved(jdbc.update(
        """UPDATE founder_revision SET state = 'DRAFT', approved_at = NULL, translated_from = ?, row_version = row_version + 1, updated_at = now()
           WHERE id = ? AND row_version = ? AND state IN ('DRAFT', 'APPROVED')""",
        translatedFrom, id, expectedRowVersion,
    ))

    fun replaceTexts(id: UUID, texts: List<FounderTextDto>) {
        jdbc.update("DELETE FROM founder_revision_text WHERE revision_id = ?", id)
        jdbc.batchUpdate("INSERT INTO founder_revision_text(revision_id, field, body) VALUES (?, ?, ?)",
            texts.map { arrayOf<Any>(id, it.field, it.body) })
    }

    fun move(id: UUID, expectedRowVersion: Long, from: RevisionState, to: RevisionState, releaseOn: LocalDate? = null) = requireMoved(jdbc.update(
        """UPDATE founder_revision SET state = ?, release_on = ?, row_version = row_version + 1, updated_at = now(),
               approved_at = CASE WHEN ? = 'APPROVED' THEN now() ELSE approved_at END,
               published_at = CASE WHEN ? IN ('PUBLISHED', 'SCHEDULED') THEN now() ELSE published_at END
           WHERE id = ? AND row_version = ? AND state = ?""",
        to.name, releaseOn, to.name, to.name, id, expectedRowVersion, from.name,
    ))

    fun deleteDraft(id: UUID, expectedRowVersion: Long) = requireMoved(
        jdbc.update("DELETE FROM founder_revision WHERE id = ? AND row_version = ? AND state IN ('DRAFT', 'APPROVED')", id, expectedRowVersion),
    )

    fun retire(subject: UUID, locale: String?, from: Set<RevisionState>, to: RevisionState): Int = jdbc.update(
        """UPDATE founder_revision SET state = ?, row_version = row_version + 1, updated_at = now()
           WHERE subject_id = ? AND (?::text IS NULL OR locale = ?) AND state = ANY(?::text[])""",
        to.name, subject, locale, locale, from.map { it.name }.toTypedArray(),
    )

    fun stops(subjects: Collection<UUID>, state: String): Map<UUID, List<FounderStop>> {
        if (subjects.isEmpty()) return emptyMap()
        return jdbc.query(
            """SELECT e.subject_id, i.position, i.geo_entity_id, i.day_no FROM founder_edition e
               JOIN founder_edition_item i ON i.edition_id = e.id
               WHERE e.subject_id = ANY(?) AND e.state = ? ORDER BY e.subject_id, i.position""",
            { rs, _ -> rs.getObject(1, UUID::class.java) to FounderStop(rs.getInt(2), rs.getObject(3, UUID::class.java), rs.getObject(4) as Int?) },
            subjects.toTypedArray(), state,
        ).groupBy({ it.first }, { it.second })
    }

    fun saveDraftStops(subject: UUID, stops: List<FounderStop>, repeatable: Boolean) {
        jdbc.update("DELETE FROM founder_edition WHERE subject_id = ? AND state = 'DRAFT'", subject)
        val id = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO founder_edition(id, subject_id, edition, state)
               SELECT ?, ?, COALESCE(max(edition), 0) + 1, 'DRAFT' FROM founder_edition WHERE subject_id = ?""", id, subject, subject,
        )
        jdbc.batchUpdate("INSERT INTO founder_edition_item(edition_id, position, geo_entity_id, day_no, repeatable) VALUES (?, ?, ?, ?, ?)",
            stops.map { arrayOf<Any?>(id, it.position, it.geoEntityId, it.day, repeatable) })
    }

    fun publishStops(subject: UUID): Boolean {
        val draft = jdbc.queryForList("SELECT id FROM founder_edition WHERE subject_id = ? AND state = 'DRAFT'", UUID::class.java, subject).firstOrNull() ?: return false
        jdbc.update("UPDATE founder_edition SET state = 'SUPERSEDED', updated_at = now() WHERE subject_id = ? AND state = 'PUBLISHED'", subject)
        jdbc.update("UPDATE founder_edition SET state = 'PUBLISHED', published_at = now(), updated_at = now() WHERE id = ?", draft)
        return true
    }

    fun marks(owner: UUID, places: Collection<UUID>?): List<FounderMark> = jdbc.query(
        """SELECT geo_entity_id, kind, observed_month FROM founder_mark
           WHERE owner_user_id = ? AND revoked_at IS NULL AND (?::uuid[] IS NULL OR geo_entity_id = ANY(?::uuid[])) ORDER BY published_at DESC, id""",
        { rs, _ -> FounderMark(rs.getObject(1, UUID::class.java), FounderMarkKind.valueOf(rs.getString(2)), rs.getObject(3, LocalDate::class.java)) },
        owner, places?.toTypedArray(), places?.toTypedArray(),
    )

    fun revokeMark(owner: UUID, place: UUID, kind: FounderMarkKind) {
        jdbc.update("UPDATE founder_mark SET revoked_at = now() WHERE owner_user_id = ? AND geo_entity_id = ? AND kind = ? AND revoked_at IS NULL", owner, place, kind.name)
    }

    fun insertMark(owner: UUID, mark: FounderMark) {
        jdbc.update("INSERT INTO founder_mark(id, owner_user_id, geo_entity_id, kind, observed_month, published_at) VALUES (?, ?, ?, ?, ?, now())",
            UUID.randomUUID(), owner, mark.geoEntityId, mark.kind.name, mark.month)
    }

    /** Unrevoked checks, including expired ones; the caller applies the validity date. */
    fun facts(owner: UUID, place: UUID?): List<FounderFact> = jdbc.query(
        """SELECT * FROM founder_fact_check WHERE owner_user_id = ? AND revoked_at IS NULL AND (?::uuid IS NULL OR geo_entity_id = ?)
           ORDER BY valid_until, fact, scope""",
        { rs, _ -> FounderFact(rs.getObject("id", UUID::class.java), rs.getObject("geo_entity_id", UUID::class.java), FounderFactDto(
            rs.getString("fact"), rs.getString("scope"), rs.getString("checked_value"), rs.getString("source"),
            rs.getObject("checked_on", LocalDate::class.java).toString(), rs.getObject("valid_until", LocalDate::class.java).toString())) },
        owner, place, place,
    )

    fun insertFact(id: UUID, owner: UUID, place: UUID, fact: FounderFactDto) {
        jdbc.update(
            """UPDATE founder_fact_check SET revoked_at = now(), revoked_reason = 'RECHECKED'
               WHERE owner_user_id = ? AND geo_entity_id = ? AND fact = ? AND scope = ? AND revoked_at IS NULL""", owner, place, fact.fact, fact.scope,
        )
        jdbc.update(
            """INSERT INTO founder_fact_check(id, owner_user_id, geo_entity_id, fact, scope, checked_value, source, checked_on, valid_until, published_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())""",
            id, owner, place, fact.fact, fact.scope, fact.value, fact.source, LocalDate.parse(fact.checkedOn), LocalDate.parse(fact.validUntil),
        )
    }

    fun revokeFact(owner: UUID, id: UUID, reason: String): Boolean = jdbc.update(
        "UPDATE founder_fact_check SET revoked_at = now(), revoked_reason = ? WHERE owner_user_id = ? AND id = ? AND revoked_at IS NULL", reason, owner, id,
    ) == 1

    fun metrics(owner: UUID): Set<String> =
        jdbc.queryForList("SELECT metric FROM founder_public_metric WHERE owner_user_id = ?", String::class.java, owner).filterNotNull().toSet()

    fun setMetric(owner: UUID, metric: String, released: Boolean) {
        if (released) jdbc.update("INSERT INTO founder_public_metric(owner_user_id, metric) VALUES (?, ?) ON CONFLICT DO NOTHING", owner, metric)
        else jdbc.update("DELETE FROM founder_public_metric WHERE owner_user_id = ? AND metric = ?", owner, metric)
    }

    fun audit(owner: UUID, action: String, target: UUID?) {
        jdbc.update("INSERT INTO founder_audit(owner_user_id, action, target_id) VALUES (?, ?, ?)", owner, action, target)
    }

    fun entities(ids: Collection<UUID>): Map<UUID, FounderEntity> = if (ids.isEmpty()) emptyMap() else jdbc.query(
        "SELECT id, entity_type, lifecycle_status FROM geo_entity WHERE id = ANY(?)",
        { rs, _ -> FounderEntity(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getString(3) == "ACTIVE") }, ids.toTypedArray(),
    ).associateBy { it.id }

    /** How each place looks on a page: its catalogue position, artwork and category. */
    fun looks(ids: Collection<UUID>): Map<UUID, FounderLook> = if (ids.isEmpty()) emptyMap() else jdbc.query(
        """SELECT e.id, ST_Y(g.point) AS latitude, ST_X(g.point) AS longitude, pd.category_code, ${placeArtKeySql("e.id", "pd.unesco_ref")} AS art_key
             FROM geo_entity e
             LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
             LEFT JOIN LATERAL (SELECT ST_PointOnSurface(geom) AS point FROM geo_entity_geometry
                 WHERE geo_entity_id = e.id AND geometry_role = 'PRIMARY' ORDER BY created_at LIMIT 1) g ON TRUE
            WHERE e.id = ANY(?)""",
        { rs, _ ->
            val point = (rs.getObject("latitude") as? Number)?.let { FounderPointDto(it.toDouble(), rs.getDouble("longitude")) }
            rs.getObject("id", UUID::class.java) to FounderLook(point, rs.getString("art_key"), rs.getString("category_code"))
        }, ids.toTypedArray(),
    ).toMap()

    /** Among [ids], attractions without a canonical Tripventory score. */
    fun unrated(ids: Collection<UUID>): List<UUID> = if (ids.isEmpty()) emptyList() else jdbc.queryForList(
        """SELECT e.id FROM geo_entity e WHERE e.id = ANY(?) AND e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
           AND NOT EXISTS (SELECT 1 FROM current_sight_score s WHERE s.geo_entity_id = e.id) ORDER BY e.id""",
        UUID::class.java, ids.toTypedArray(),
    ).filterNotNull()

    fun externalKey(id: UUID): String? = jdbc.queryForList(
        """SELECT identifier_type || ':' || identifier_value FROM geo_entity_identifier WHERE geo_entity_id = ?
           ORDER BY (identifier_type IN ('IATA', 'CURATED', 'UNESCO_WHC')) DESC, identifier_type, identifier_value LIMIT 1""",
        String::class.java, id,
    ).firstOrNull()

    fun airportId(iata: String): UUID? = jdbc.queryForList(
        """SELECT i.geo_entity_id FROM geo_entity_identifier i JOIN geo_entity e ON e.id = i.geo_entity_id
           WHERE i.identifier_type = 'IATA' AND i.identifier_value = ? AND e.entity_type = 'AIRPORT' AND e.lifecycle_status = 'ACTIVE' LIMIT 2""",
        UUID::class.java, iata,
    ).singleOrNull()

    fun planByRequest(user: UUID, request: UUID): StoredPlan? = jdbc.query(
        "SELECT id, title, starts_on, request_digest FROM travel_plan WHERE user_id = ? AND request_id = ?", { rs, _ -> rs.plan() }, user, request,
    ).firstOrNull()

    fun plans(user: UUID): List<StoredPlan> = jdbc.query(
        "SELECT id, title, starts_on, request_digest FROM travel_plan WHERE user_id = ? ORDER BY starts_on, id", { rs, _ -> rs.plan() }, user,
    )

    fun insertPlan(user: UUID, request: UUID, plan: StoredPlan, stops: List<Pair<UUID, LocalDate>>) {
        jdbc.update("INSERT INTO travel_plan(id, user_id, request_id, request_digest, title, starts_on) VALUES (?, ?, ?, ?, ?, ?)",
            plan.id, user, request, plan.digest, plan.title, plan.startsOn)
        jdbc.batchUpdate("INSERT INTO travel_plan_stop(plan_id, position, geo_entity_id, planned_on) VALUES (?, ?, ?, ?)",
            stops.mapIndexed { index, (place, day) -> arrayOf<Any>(plan.id, index + 1, place, day) })
    }

    fun planStops(plans: Collection<UUID>): Map<UUID, List<Pair<UUID, LocalDate>>> = if (plans.isEmpty()) emptyMap() else jdbc.query(
        "SELECT plan_id, geo_entity_id, planned_on FROM travel_plan_stop WHERE plan_id = ANY(?) ORDER BY plan_id, position",
        { rs, _ -> rs.getObject(1, UUID::class.java) to (rs.getObject(2, UUID::class.java) to rs.getObject(3, LocalDate::class.java)) },
        plans.toTypedArray(),
    ).groupBy({ it.first }, { it.second })

    fun deletePlan(user: UUID, id: UUID): Boolean = jdbc.update("DELETE FROM travel_plan WHERE user_id = ? AND id = ?", user, id) == 1

    private fun requireMoved(rows: Int) {
        if (rows != 1) throw ConflictException("This draft changed on another device. Reload it before you continue.")
    }

    private fun ResultSet.subject() = FounderSubject(
        getObject("id", UUID::class.java), FounderSubjectKind.valueOf(getString("kind")), getObject("geo_entity_id", UUID::class.java),
        getString("slug"), getObject("completed_on", LocalDate::class.java),
    )

    private fun ResultSet.revision() = FounderRevision(
        getObject("id", UUID::class.java), getObject("subject_id", UUID::class.java), getString("locale"), getInt("revision"),
        RevisionState.valueOf(getString("state")), getLong("row_version"), getObject("translated_from", UUID::class.java),
        getObject("release_on", LocalDate::class.java), getTimestamp("published_at")?.toInstant()?.atZone(java.time.ZoneOffset.UTC)?.toLocalDate(),
    )

    private fun ResultSet.plan() = StoredPlan(getObject(1, UUID::class.java), getString(2), getObject(3, LocalDate::class.java), getString(4))
}
