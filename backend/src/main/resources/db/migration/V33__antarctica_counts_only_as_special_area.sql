-- TV-108: Antarctica is an ISO 3166-1 entry but not a country; it counts only when the "special areas" definition is switched on.
DELETE FROM geo_entity_country_category
 WHERE category_code = 'ISO_3166_1_ENTITY'
   AND geo_entity_id IN (SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'AQ');
