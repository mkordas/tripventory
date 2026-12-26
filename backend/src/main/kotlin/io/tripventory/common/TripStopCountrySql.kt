package io.tripventory.common

/**
 * Resolve the location whose country links a trip stop can use. Like FootprintPolicy,
 * prefer an attraction's direct units, then its city. Stops carry no country-side
 * selection, so a cross-border attraction contributes no country or flag.
 * The alias is a fixed SQL identifier from the caller.
 */
internal fun tripStopCountryOrigin(place: String) = """
    CASE WHEN $place.entity_type = 'CITY' THEN $place.id
         WHEN $place.entity_type = 'ATTRACTION' THEN (
             SELECT CASE WHEN count(DISTINCT unit.id) = 1 THEN source.id END
               FROM (SELECT $place.id AS id, 0 AS priority
                     UNION ALL
                     SELECT city.parent_geo_entity_id, 1
                       FROM geo_entity_relationship city
                      WHERE city.child_geo_entity_id = $place.id
                        AND city.relationship_type = 'WITHIN_CITY_BOUNDARY') source
               JOIN geo_entity_relationship link ON link.child_geo_entity_id = source.id
               JOIN geo_entity unit ON unit.id = link.parent_geo_entity_id AND unit.entity_type = 'TERRITORIAL_UNIT'
              WHERE link.relationship_type <> 'WITHIN_CITY_BOUNDARY'
              GROUP BY source.id, source.priority
              ORDER BY source.priority, source.id
              LIMIT 1
         )
    END
""".trimIndent()
