package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.countries.application.TouristArrivals
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import java.sql.ResultSet

/** Same parent selection as the place snapshot: direct territorial parents plus the first explicit city boundary.
 * Only one distinct eligible country supplies a tier; transboundary places never inherit an arbitrary country.
 * Indexed, correlated lookups on the requested attraction, not a global graph read.
 */
internal fun attractionCountryRaritySql(entityId: String): String = """
    (SELECT CASE WHEN COUNT(*) = 1 THEN ARRAY[MIN(parent.iso2), MIN(parent.map_key)] ELSE ARRAY[]::text[] END
       FROM (
           SELECT DISTINCT unit.geo_entity_id, trim(unit.iso_3166_1_alpha2)::text AS iso2, trim(unit.map_key)::text AS map_key
             FROM geo_entity_relationship rel
             JOIN geo_entity country ON country.id = rel.parent_geo_entity_id AND country.entity_type = 'TERRITORIAL_UNIT'
             JOIN territorial_unit_detail unit ON unit.geo_entity_id = country.id
            WHERE rel.child_geo_entity_id IN ($entityId,
                (SELECT r.parent_geo_entity_id FROM geo_entity_relationship r
                  JOIN geo_entity city ON city.id = r.parent_geo_entity_id AND city.entity_type = 'CITY'
                 WHERE r.child_geo_entity_id = $entityId AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
                 ORDER BY r.parent_geo_entity_id LIMIT 1))
              AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
              AND unit.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
       ) parent)
""".trimIndent()

internal fun ResultSet.attractionCountryRarity(): RarityTier? {
    val keys = (getArray("country_rarity_keys").array as Array<*>)
    if (keys.size != 2) return null
    return TouristArrivals.of(keys[0]?.toString(), keys[1]?.toString()?.takeIf(String::isNotBlank))
        ?.let { CountryRarity.of(it)?.tier }
}
