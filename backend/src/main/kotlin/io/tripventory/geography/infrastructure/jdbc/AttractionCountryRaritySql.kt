package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.countries.application.TouristArrivals
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import java.sql.ResultSet

/** Same parent selection as the place snapshot: direct territorial parents plus the first explicit city boundary.
 * A transboundary place takes the lowest tier among all its countries (its easiest side to reach), never an
 * arbitrary one, and has no country tier while any of them is unknown.
 * Indexed, correlated lookups on the requested attraction, not a global graph read.
 */
internal fun attractionCountryRaritySql(entityId: String): String = """
    (SELECT COALESCE(ARRAY_AGG(COALESCE(parent.iso2, '') || '|' || COALESCE(parent.map_key, '')), ARRAY[]::text[])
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

private fun ResultSet.countryRarityKeys(): List<String> =
    (getArray("country_rarity_keys").array as Array<*>).map { it.toString() }

internal fun ResultSet.attractionCountryRarity(): RarityTier? = CountryRarity.mostAccessible(
    countryRarityKeys().map { key ->
        val iso2 = key.substringBefore('|').takeIf(String::isNotBlank)
        val mapKey = key.substringAfter('|').takeIf(String::isNotBlank)
        TouristArrivals.of(iso2, mapKey)?.let { CountryRarity.of(it)?.tier }
    }
)

internal fun ResultSet.attractionSpansCountries(): Boolean = countryRarityKeys().size > 1
