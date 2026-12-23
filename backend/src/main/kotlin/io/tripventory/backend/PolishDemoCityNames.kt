package io.tripventory.backend

import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/** Polish display aliases for synthetic trip stops; canonical cities and any existing Polish names stay untouched. */
internal fun seedPolishDemoCityNames(jdbc: JdbcTemplate) {
    listOf(
        Triple("SK", "Bratislava", "Bratysława"),
        Triple("CZ", "Prague", "Praga"),
        Triple("HU", "Budapest", "Budapeszt"),
    ).forEach { (iso2, canonical, polish) ->
        val cityId = UUID.nameUUIDFromBytes("LOCAL_DEMO:CITY:$iso2:$canonical".toByteArray())
        val nameId = UUID.nameUUIDFromBytes("LOCAL_DEMO:CITY_NAME:$cityId:pl".toByteArray())
        jdbc.update(
            """INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code)
               SELECT ?, e.id, ?, 'pl', 'ALIAS', 'LOCAL_DEMO'
                 FROM geo_entity e
                WHERE e.id = ? AND e.entity_type = 'CITY' AND e.canonical_name = ?
                  AND EXISTS (SELECT 1 FROM geo_entity_relationship r
                      JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND r.relationship_type = 'CONTAINS'
                       AND r.source_code = 'LOCAL_DEMO' AND t.iso_3166_1_alpha2 = ?)
                  AND NOT EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id
                      AND (lower(n.language_tag) = 'pl' OR lower(n.language_tag) LIKE 'pl-%'))
               ON CONFLICT DO NOTHING""".trimIndent(),
            nameId, polish, cityId, canonical, iso2,
        )
    }
}
