package io.tripventory.story.signature

import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.SignaturePlaceSuggestionDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.story.application.StorySignaturePlacesPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * Runtime evaluator for OD-64 city-becomes-attraction equivalents and OD-62 Signature Places suggestions.
 *
 * - Strictly driven by the reviewed static TSV catalogues ([SignaturePlaceCatalogLoader]); never guesses at runtime.
 * - Enforces suppression on transit, drove-through, business-only, "from afar", historical non-existence,
 *   and negation anywhere in the story (before OR after a positive mention).
 * - Honors per-visit `justTheTown` toggles and rejected suggestion keys so retries never flip user decisions back.
 */
@Service
class SignaturePlaceEngine(
    private val loader: SignaturePlaceCatalogLoader,
    private val jdbc: JdbcTemplate
) : StorySignaturePlacesPort {

    fun lookupCityEquivalents(cityIds: Collection<UUID>): List<CityEquivalentDto> {
        if (cityIds.isEmpty()) return emptyList()
        val idArray = cityIds.distinct().toTypedArray()
        val mappedByRef = loader.equivalentsByUnescoRef
        if (mappedByRef.isEmpty()) return emptyList()

        return jdbc.query(
            """SELECT c.id AS city_id, c.canonical_name AS city_name,
                      a.id AS attraction_id, a.canonical_name AS attraction_name,
                      pd.unesco_ref
                 FROM geo_entity c
                 JOIN geo_entity_relationship r
                   ON r.parent_geo_entity_id = c.id AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
                  AND r.source_code = ?
                 JOIN geo_entity a ON a.id = r.child_geo_entity_id AND a.lifecycle_status = 'ACTIVE'
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = a.id
                WHERE c.id = ANY (?::uuid[])
                  AND c.entity_type = 'CITY' AND c.lifecycle_status = 'ACTIVE'""".trimIndent(),
            { rs, _ ->
                val ref = rs.getString("unesco_ref")
                val row = ref?.let { mappedByRef[it] } ?: return@query null
                CityEquivalentDto(
                    cityGeoEntityId = rs.getObject("city_id", UUID::class.java).toString(),
                    cityName = rs.getString("city_name"),
                    attractionGeoEntityId = rs.getObject("attraction_id", UUID::class.java).toString(),
                    attractionName = rs.getString("attraction_name"),
                    unescoRef = ref,
                    rationale = row.rationale
                )
            },
            SignaturePlaceCatalogImporter.SOURCE_CODE, idArray
        ).filterNotNull()
    }

    override fun enrichVisitsWithCityEquivalents(
        visits: List<StoryVisitDraftDto>,
        suppressedContexts: Set<String>,
        tripYear: Int?,
        justTheTownKeys: Set<String>
    ): List<StoryVisitDraftDto> {
        val cityIds = visits.filter { it.entityType == "CITY" && it.geoEntityId != null }
            .mapNotNull { runCatching { UUID.fromString(it.geoEntityId) }.getOrNull() }
        if (cityIds.isEmpty()) return visits

        val eqByCity = lookupCityEquivalents(cityIds).associateBy { it.cityGeoEntityId }
        if (eqByCity.isEmpty()) return visits
        val normalizedCtx = suppressedContexts.map { it.trim().uppercase() }.toSet()
        val globalSuppression = normalizedCtx.any { it in SUPPRESSING_CONTEXTS }

        return visits.map { visit ->
            val cityId = visit.geoEntityId ?: return@map visit
            if (visit.entityType != "CITY") return@map visit
            val eq = eqByCity[cityId] ?: return@map visit
            val row = eq.unescoRef?.let { loader.equivalentsByUnescoRef[it] } ?: return@map visit

            val visitYear = visit.time.startsOn?.take(4)?.toIntOrNull() ?: tripYear
            val beforeExistence = row.historicalFromYear != null && visitYear != null && visitYear < row.historicalFromYear
            val visitSuppressed = isVisitSuppressed(visit)
            if (globalSuppression || visitSuppressed || beforeExistence) {
                return@map visit
            }
            val keepTown = visit.clientKey in justTheTownKeys
            if (keepTown) {
                visit.copy(
                    justTheTown = true,
                    mappedFromCityId = null,
                    mappedFromCityName = null
                )
            } else {
                val attrId = UUID.fromString(eq.attractionGeoEntityId)
                val countrySides = loadCountrySideIds(attrId)
                val slug = loadCuratedArtSlug(attrId)
                visit.copy(
                    geoEntityId = eq.attractionGeoEntityId,
                    displayName = eq.attractionName,
                    entityType = "ATTRACTION",
                    mappedFromCityId = eq.cityGeoEntityId,
                    mappedFromCityName = eq.cityName,
                    justTheTown = false,
                    isVisibleCity = false,
                    countrySideIds = countrySides,
                    provenanceNote = row.rationale,
                    artSlug = slug
                )
            }
        }
    }

    override fun suggestForJourneys(
        journeys: List<StoryJourneyDraftDto>,
        visitedInHistory: Set<UUID>,
        rejectedKeys: Set<String>,
        suppressedEntities: Set<String>
    ): List<SignaturePlaceSuggestionDto> {
        val rulesByCity = loader.signatureRules.groupBy { "${it.cityCountryIso3}:${it.cityName.lowercase()}" }
        if (rulesByCity.isEmpty()) return emptyList()
        val alpha2ToAlpha3 = loadAlpha2ToAlpha3()
        val suppressedLower = suppressedEntities.map { it.trim().lowercase() }.toSet()
        val out = mutableListOf<SignaturePlaceSuggestionDto>()
        val seenKeys = mutableSetOf<String>()

        journeys.filter { it.included }.forEach { journey ->
            val tripYear = journey.time.startsOn?.take(4)?.toIntOrNull()
            journey.visits.filter { it.included && it.geoEntityId != null }.forEach { visit ->
                // Per-occurrence negative evidence suppresses suggestions for THIS visit only (never others).
                if (isVisitSuppressed(visit)) return@forEach
                // Determine city context: either the visit itself is a CITY, or it was substituted from a city (skip duplicating that exact equivalent).
                if (visit.entityType != "CITY" && visit.mappedFromCityId == null) return@forEach
                val cityName = (visit.mappedFromCityName ?: visit.displayName ?: visit.rawMention).lowercase()
                val rawCode = visit.countryCode?.uppercase() ?: return@forEach
                val countryIso3 = if (rawCode.length == 2) alpha2ToAlpha3[rawCode] ?: rawCode else rawCode
                val matchingRules = rulesByCity["$countryIso3:$cityName"] ?: return@forEach
                val visitYear = visit.time.startsOn?.take(4)?.toIntOrNull() ?: tripYear

                matchingRules.forEach { rule ->
                    val ref = rule.attractionUnescoRef ?: return@forEach
                    val target = resolveAttractionEntity(ref, rule.curatedSlug) ?: return@forEach
                    val targetIdStr = target.first.toString()
                    // Avoid suggesting the exact same attraction the visit already represents!
                    if (visit.geoEntityId == targetIdStr) return@forEach
                    val suggestionKey = "${journey.clientKey}:${visit.clientKey}:$ref"
                    if (!seenKeys.add(suggestionKey)) return@forEach

                    val visitSuppressedLower = visit.suppressedReasons.map { it.trim().lowercase() }.toSet()
                    val suppressedByNegation = target.second.lowercase() in suppressedLower ||
                        cityName in suppressedLower ||
                        (rule.curatedSlug?.lowercase() in suppressedLower) ||
                        target.second.lowercase() in visitSuppressedLower
                    val beforeExistence = rule.historicalFromYear != null && visitYear != null && visitYear < rule.historicalFromYear
                    if (suppressedByNegation || beforeExistence) return@forEach

                    val rejected = suggestionKey in rejectedKeys
                    val preselected = rule.preselectAllowed && !visit.justTheTown && !rejected && target.first !in visitedInHistory
                    out += SignaturePlaceSuggestionDto(
                        suggestionKey = suggestionKey,
                        targetGeoEntityId = targetIdStr,
                        targetName = target.second,
                        targetUnescoRef = ref,
                        destinationGeoEntityId = visit.mappedFromCityId ?: visit.geoEntityId!!,
                        destinationName = visit.mappedFromCityName ?: visit.displayName ?: visit.rawMention,
                        destinationCountryCode = visit.countryCode,
                        destinationFlagEmoji = visit.flagEmoji,
                        visitClientKey = visit.clientKey,
                        journeyClientKey = journey.clientKey,
                        associationClass = rule.associationClass,
                        preselected = preselected,
                        selected = preselected,
                        rejected = rejected,
                        rationale = rule.rationale,
                        artSlug = loadCuratedArtSlug(target.first) ?: rule.curatedSlug?.let { "sight-$it" },
                        categoryCode = "LANDMARK",
                        isInWorldSet = true,
                        alreadyInHistory = target.first in visitedInHistory
                    )
                }
            }
        }
        return out
    }

    private fun isVisitSuppressed(visit: StoryVisitDraftDto): Boolean {
        val ctx = visit.sightingContext?.trim()?.uppercase()
        if (ctx != null && ctx in SUPPRESSING_CONTEXTS) return true
        return visit.suppressedReasons.any { it.trim().uppercase() in SUPPRESSING_CONTEXTS }
    }

    private fun resolveAttractionEntity(unescoRef: String, curatedSlug: String?): Pair<UUID, String>? {
        jdbc.query(
            """SELECT g.id, g.canonical_name FROM geo_entity g
                 JOIN place_detail pd ON pd.geo_entity_id = g.id
                WHERE pd.unesco_ref = ? AND g.lifecycle_status = 'ACTIVE'
                LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) }, unescoRef
        ).firstOrNull()?.let { return it }
        if (!curatedSlug.isNullOrBlank()) {
            return jdbc.query(
                """SELECT g.id, g.canonical_name FROM geo_entity g
                     JOIN geo_entity_external_id e ON e.geo_entity_id = g.id
                    WHERE e.source_code = 'TRIPVENTORY_CURATED_SIGHT' AND e.external_id = ?
                      AND g.lifecycle_status = 'ACTIVE'
                    LIMIT 1""".trimIndent(),
                { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) }, curatedSlug
            ).firstOrNull()
        }
        return null
    }

    private fun loadAlpha2ToAlpha3(): Map<String, String> = jdbc.query(
        "SELECT upper(iso_3166_1_alpha2), upper(iso_3166_1_alpha3) FROM territorial_unit_detail WHERE iso_3166_1_alpha2 IS NOT NULL AND iso_3166_1_alpha3 IS NOT NULL",
        { rs, _ -> rs.getString(1) to rs.getString(2) }
    ).toMap()

    private fun loadCountrySideIds(entityId: UUID): List<String> = jdbc.query(
        """SELECT r.parent_geo_entity_id FROM geo_entity_relationship r
             JOIN geo_entity p ON p.id = r.parent_geo_entity_id AND p.entity_type = 'TERRITORIAL_UNIT'
            WHERE r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN'
            ORDER BY r.parent_geo_entity_id""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java).toString() }, entityId
    )

    private fun loadCuratedArtSlug(entityId: UUID): String? {
        val artSql = io.tripventory.geography.infrastructure.jdbc.placeArtKeySql("g.id", "pd.unesco_ref")
        return jdbc.query(
            """SELECT ($artSql) AS art_key
                 FROM geo_entity g
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = g.id
                WHERE g.id = ?
                LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getString("art_key") }, entityId
        ).firstOrNull()
    }

    companion object {
        private val SUPPRESSING_CONTEXTS = setOf(
            "TRANSIT", "TRANSIT_ONLY", "DROVE_THROUGH", "BUSINESS_NO_SIGHTSEEING",
            "BUSINESS_ONLY", "EXTERIOR_ONLY", "FROM_AFAR", "NEGATED", "CLOSED"
        )
    }
}
