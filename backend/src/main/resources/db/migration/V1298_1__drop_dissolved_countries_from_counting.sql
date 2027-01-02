-- Netherlands Antilles (AN) and Serbia and Montenegro (CS) no longer exist, so they are not countries left to visit.
-- The entities stay for history; without a category no country definition counts or lists them.
UPDATE geo_entity SET lifecycle_status = 'HISTORICAL', updated_at = now()
 WHERE id IN (SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 IN ('AN', 'CS'));

DELETE FROM geo_entity_country_category
 WHERE geo_entity_id IN (SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 IN ('AN', 'CS'));
