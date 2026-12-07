-- TV-107: ISO Expanded is split into four groups (BQ, GG, SH, SJ) that can be switched on together or one by one.
-- A group replaces the composite ISO entity it splits up, so each group changes the count by its units minus one:
-- BQ +2 (Bonaire, Sint Eustatius, Saba), GG +2 (Guernsey, Alderney, Sark), SH +2 (Saint Helena, Ascension, Tristan da Cunha), SJ +1 (Svalbard, Jan Mayen).
ALTER TABLE country_category DROP CONSTRAINT ck_country_category_code;
ALTER TABLE country_category ADD CONSTRAINT ck_country_category_code CHECK (category_code IN (
    'UN_MEMBER_STATE','UN_OBSERVER_STATE','SOVEREIGN_STATE','ISO_3166_1_ENTITY',
    'UK_CONSTITUENT_COUNTRY','ISO_EXPANDED','DEPENDENT_TERRITORY','DE_FACTO_ENTITY','DISPUTED_AREA','SPECIAL_AREA',
    'CROWN_DEPENDENCY','ASSOCIATED_STATE','SPECIAL_ADMINISTRATIVE_REGION',
    'DE_FACTO_KOSOVO','DE_FACTO_NORTHERN_CYPRUS','DE_FACTO_CAUCASUS','DE_FACTO_TAIWAN','DE_FACTO_TRANSNISTRIA','DE_FACTO_SOMALILAND',
    'ISO_EXPANDED_BQ','ISO_EXPANDED_GG','ISO_EXPANDED_SH','ISO_EXPANDED_SJ'
));

INSERT INTO country_category(category_code, name_key, description_key, default_included, display_order) VALUES
    ('ISO_EXPANDED_BQ', 'country.category.iso_expanded_bq', 'country.category.iso_expanded_bq_desc', FALSE, 46),
    ('ISO_EXPANDED_GG', 'country.category.iso_expanded_gg', 'country.category.iso_expanded_gg_desc', FALSE, 47),
    ('ISO_EXPANDED_SH', 'country.category.iso_expanded_sh', 'country.category.iso_expanded_sh_desc', FALSE, 48),
    ('ISO_EXPANDED_SJ', 'country.category.iso_expanded_sj', 'country.category.iso_expanded_sj_desc', FALSE, 49)
ON CONFLICT (category_code) DO UPDATE SET
    name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key, display_order = EXCLUDED.display_order;

INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note)
SELECT pair.entity_id, pair.category_code, 'CURATED', 'ISO Expanded group selectable on its own'
  FROM (VALUES
    ('10000000-0000-4000-8000-000000000011'::uuid, 'ISO_EXPANDED_BQ'),
    ('10000000-0000-4000-8000-000000000012'::uuid, 'ISO_EXPANDED_BQ'),
    ('10000000-0000-4000-8000-000000000007'::uuid, 'ISO_EXPANDED_BQ'),
    ('10000000-0000-4000-8000-000000000019'::uuid, 'ISO_EXPANDED_GG'),
    ('10000000-0000-4000-8000-000000000013'::uuid, 'ISO_EXPANDED_GG'),
    ('10000000-0000-4000-8000-000000000014'::uuid, 'ISO_EXPANDED_GG'),
    ('10000000-0000-4000-8000-00000000001a'::uuid, 'ISO_EXPANDED_SH'),
    ('10000000-0000-4000-8000-000000000015'::uuid, 'ISO_EXPANDED_SH'),
    ('10000000-0000-4000-8000-000000000016'::uuid, 'ISO_EXPANDED_SH'),
    ('10000000-0000-4000-8000-000000000017'::uuid, 'ISO_EXPANDED_SJ'),
    ('10000000-0000-4000-8000-000000000018'::uuid, 'ISO_EXPANDED_SJ')
  ) AS pair(entity_id, category_code)
  JOIN geo_entity e ON e.id = pair.entity_id
ON CONFLICT (geo_entity_id, category_code) DO NOTHING;

-- The units now belong to their group; the combined category stays only as the label of the "all four" switch.
DELETE FROM geo_entity_country_category WHERE category_code = 'ISO_EXPANDED';

-- Anyone who had the combined option on keeps all four groups on.
INSERT INTO user_country_category_preference(user_id, category_code, included, updated_at)
SELECT old.user_id, grp.category_code, old.included, now()
  FROM user_country_category_preference old
  CROSS JOIN (VALUES ('ISO_EXPANDED_BQ'),('ISO_EXPANDED_GG'),('ISO_EXPANDED_SH'),('ISO_EXPANDED_SJ')) AS grp(category_code)
 WHERE old.category_code = 'ISO_EXPANDED'
ON CONFLICT (user_id, category_code) DO NOTHING;
DELETE FROM user_country_category_preference WHERE category_code = 'ISO_EXPANDED';

-- Each group replaces its composite ISO entity (found by ISO code; on a fresh database the catalogue sync writes the same rows).
INSERT INTO country_category_replacement(category_code, geo_entity_id)
SELECT 'ISO_EXPANDED_' || unit.iso_3166_1_alpha2, unit.geo_entity_id
  FROM territorial_unit_detail unit WHERE unit.iso_3166_1_alpha2 IN ('BQ','GG','SH','SJ')
ON CONFLICT DO NOTHING;
