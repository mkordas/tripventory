package io.tripventory.sights.api

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.SightCatalogItemDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/sights")
class SightCatalogController(
    private val jdbc: JdbcTemplate,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping("/top-1000")
    fun top1000(
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<SightCatalogItemDto> {
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        val userId = currentUser.requireUserId()
        return jdbc.query(
            """SELECT entry.id AS catalog_entry_id, entity.id AS geo_entity_id, entry.rank,
                      entry.category_code,
                      COALESCE(
                        (SELECT name.name FROM geo_entity_name name
                          WHERE name.geo_entity_id = entity.id
                            AND lower(name.language_tag) IN (?, ?, 'en')
                          ORDER BY CASE lower(name.language_tag)
                                     WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                   name.is_preferred_name DESC, name.name_type, name.name
                          LIMIT 1), entity.canonical_name) AS display_name,
                      (SELECT COALESCE(
                          (SELECT country_name.name FROM geo_entity_name country_name
                            WHERE country_name.geo_entity_id = country.id
                              AND lower(country_name.language_tag) IN (?, ?, 'en')
                            ORDER BY CASE lower(country_name.language_tag)
                                       WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                     country_name.is_preferred_name DESC, country_name.name_type
                            LIMIT 1), country.canonical_name)
                         FROM geo_entity_relationship relation
                         JOIN geo_entity country ON country.id = relation.parent_geo_entity_id
                        WHERE relation.child_geo_entity_id = entity.id
                          AND relation.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                          AND country.entity_type = 'TERRITORIAL_UNIT'
                        ORDER BY country.canonical_name LIMIT 1) AS country_name,
                      entry.illustration_asset_key,
                      (SELECT localization.short_description
                         FROM sight_catalog_localization localization
                        WHERE localization.catalog_entry_id = entry.id
                          AND lower(localization.language_tag) IN (?, ?, 'en')
                        ORDER BY CASE lower(localization.language_tag)
                                   WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END
                        LIMIT 1) AS short_description,
                      EXISTS(SELECT 1 FROM visit_episode visit
                              WHERE visit.user_id = ? AND visit.geo_entity_id = entity.id) AS visited
                 FROM sight_collection collection
                 JOIN sight_catalog_entry entry ON entry.collection_id = collection.id AND entry.active = TRUE
                 JOIN geo_entity entity ON entity.id = entry.geo_entity_id
                WHERE collection.collection_code = 'TOP_1000_SIGHTS'
                  AND entity.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                ORDER BY entry.rank
                LIMIT 1000""".trimIndent(),
            { rs, _ -> SightCatalogItemDto(
                rs.getObject("catalog_entry_id", UUID::class.java).toString(),
                rs.getObject("geo_entity_id", UUID::class.java).toString(),
                rs.getInt("rank"), rs.getString("category_code"), rs.getString("display_name"),
                rs.getString("country_name"), rs.getString("illustration_asset_key"),
                rs.getString("short_description"), rs.getBoolean("visited")
            ) },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            userId
        )
    }
}
