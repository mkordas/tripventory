package io.tripventory.intelligence.infrastructure.jdbc

import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

data class CountryMatch(val id: UUID, val name: String, val isoAlpha2: String?, val inLens: Boolean)

/** Indexed, parameterized reads for bulk country history staging (TV-700); never loads the catalogue. */
@Repository
class JdbcCountryHistoryRepository(private val jdbc: JdbcTemplate) {
    fun manualMarkingAllowed(userId: UUID): Boolean = jdbc.query(
        "SELECT allow_manual_country_marking FROM user_country_counting_options WHERE user_id = ?",
        { rs, _ -> rs.getBoolean(1) }, userId
    ).firstOrNull() ?: false

    /**
     * 1) a country whose official name or ISO code is the text wins alone; 2) otherwise every country whose name or translation is
     * the text or starts with it as a whole word ("Congo" -> both Congos); 3) otherwise a plain prefix.
     */
    fun findCountries(userId: UUID, text: String): List<CountryMatch> {
        val key = text.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        val official = query(userId, "lower(e.canonical_name) = ? OR lower(d.iso_3166_1_alpha2) = ? OR lower(d.iso_3166_1_alpha3) = ?", key, key, key)
        if (official.isNotEmpty()) return official
        val escaped = key.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val words = query(
            userId,
            "lower(e.canonical_name) LIKE ? OR lower(e.canonical_name) LIKE ? OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id " +
                "AND (lower(n.name) = ? OR lower(n.name) LIKE ? OR lower(n.name) LIKE ?))",
            "$escaped %", "$escaped-%", key, "$escaped %", "$escaped-%"
        )
        if (words.isNotEmpty()) return words
        val prefix = "$escaped%"
        return query(userId, "lower(e.canonical_name) LIKE ? OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND lower(n.name) LIKE ?)", prefix, prefix)
    }

    fun byMapKey(userId: UUID, key: String): CountryMatch? =
        query(userId, "coalesce(nullif(d.map_key, ''), trim(d.iso_3166_1_alpha3)) = ?", key).singleOrNull()

    fun findCountry(userId: UUID, id: UUID): CountryMatch? = query(userId, "e.id = ?", id).firstOrNull()

    private fun query(userId: UUID, condition: String, vararg args: Any): List<CountryMatch> = jdbc.query(
        """SELECT e.id, e.canonical_name, d.iso_3166_1_alpha2,
                  EXISTS (SELECT 1 FROM geo_entity_country_category gc
                            JOIN country_category cc ON cc.category_code = gc.category_code
                            LEFT JOIN user_country_category_preference p ON p.user_id = ? AND p.category_code = gc.category_code
                           WHERE gc.geo_entity_id = e.id AND coalesce(p.included, cc.default_included)) AS in_lens
           FROM geo_entity e JOIN territorial_unit_detail d ON d.geo_entity_id = e.id
           WHERE e.entity_type = 'TERRITORIAL_UNIT' AND e.canonical_entity_id IS NULL AND e.lifecycle_status = 'ACTIVE'
             AND EXISTS (SELECT 1 FROM geo_entity_country_category g WHERE g.geo_entity_id = e.id)
             AND ($condition)
           ORDER BY e.canonical_name LIMIT 20""".trimIndent(),
        { rs, _ -> CountryMatch(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getString(3)?.trim(), rs.getBoolean(4)) },
        userId, *args
    )

    /** An active visit of this country with the same precision and dates exists; an UNKNOWN memory is covered by any active visit. */
    fun hasSameVisit(userId: UUID, countryId: UUID, precision: VisitDatePrecision, start: LocalDate?, end: LocalDate?): Boolean = jdbc.queryForObject(
        """SELECT EXISTS (SELECT 1 FROM visit_episode v JOIN activity a ON a.id = v.activity_id
                           WHERE v.user_id = ? AND v.geo_entity_id = ?
                             AND (? OR (v.date_precision = ? AND v.starts_on IS NOT DISTINCT FROM ? AND v.ends_on IS NOT DISTINCT FROM ?))
                             AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')""".trimIndent(),
        Boolean::class.java, userId, countryId, precision == VisitDatePrecision.UNKNOWN, precision.name, start, end
    ) ?: false

    /** Another pending country-history proposal covers this memory (same rule as [hasSameVisit]); [exceptId] is the one being edited. */
    fun hasSamePending(
        userId: UUID, countryId: UUID, precision: VisitDatePrecision, start: LocalDate?, end: LocalDate?, exceptId: UUID? = null
    ): Boolean = jdbc.queryForObject(
        """SELECT EXISTS (SELECT 1 FROM import_staging_proposal
                           WHERE user_id = ? AND proposal_type = 'VISIT_PROPOSAL' AND source = 'COUNTRY_HISTORY'
                             AND (?::uuid IS NULL OR id <> ?::uuid)
                             AND details ->> 'geoEntityId' = ?
                             AND (? OR (details ->> 'precision' = ? AND details ->> 'startsOn' IS NOT DISTINCT FROM ?
                                        AND details ->> 'endsOn' IS NOT DISTINCT FROM ?)))""".trimIndent(),
        Boolean::class.java, userId, exceptId, exceptId, countryId.toString(), precision == VisitDatePrecision.UNKNOWN,
        precision.name, start?.toString(), end?.toString()
    ) ?: false
}
