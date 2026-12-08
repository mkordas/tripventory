-- TV-108: V33 took Antarctica out of the ISO 3166-1 grouping; the owner decided to keep ISO grouping, so it is a member again.
INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code)
SELECT geo_entity_id, 'ISO_3166_1_ENTITY', 'ISO_3166_1_CLDR'
  FROM territorial_unit_detail
 WHERE iso_3166_1_alpha2 = 'AQ'
ON CONFLICT (geo_entity_id, category_code) DO NOTHING;
