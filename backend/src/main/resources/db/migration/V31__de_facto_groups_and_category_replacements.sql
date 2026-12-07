-- TV-102: de facto entities become separately switchable groups, and a category can replace an entity it splits up.
ALTER TABLE country_category DROP CONSTRAINT ck_country_category_code;
ALTER TABLE country_category ADD CONSTRAINT ck_country_category_code CHECK (category_code IN (
    'UN_MEMBER_STATE','UN_OBSERVER_STATE','SOVEREIGN_STATE','ISO_3166_1_ENTITY',
    'UK_CONSTITUENT_COUNTRY','ISO_EXPANDED','DEPENDENT_TERRITORY','DE_FACTO_ENTITY','DISPUTED_AREA','SPECIAL_AREA',
    'CROWN_DEPENDENCY','ASSOCIATED_STATE','SPECIAL_ADMINISTRATIVE_REGION',
    'DE_FACTO_KOSOVO','DE_FACTO_NORTHERN_CYPRUS','DE_FACTO_CAUCASUS','DE_FACTO_TAIWAN','DE_FACTO_TRANSNISTRIA','DE_FACTO_SOMALILAND'
));

INSERT INTO country_category(category_code, name_key, description_key, default_included, display_order) VALUES
    ('DE_FACTO_KOSOVO', 'country.category.de_facto_kosovo', 'country.category.de_facto_kosovo_desc', FALSE, 21),
    ('DE_FACTO_NORTHERN_CYPRUS', 'country.category.de_facto_northern_cyprus', 'country.category.de_facto_northern_cyprus_desc', FALSE, 22),
    ('DE_FACTO_CAUCASUS', 'country.category.de_facto_caucasus', 'country.category.de_facto_caucasus_desc', FALSE, 23),
    ('DE_FACTO_TAIWAN', 'country.category.de_facto_taiwan', 'country.category.de_facto_taiwan_desc', FALSE, 24),
    ('DE_FACTO_TRANSNISTRIA', 'country.category.de_facto_transnistria', 'country.category.de_facto_transnistria_desc', FALSE, 25),
    ('DE_FACTO_SOMALILAND', 'country.category.de_facto_somaliland', 'country.category.de_facto_somaliland_desc', FALSE, 26)
ON CONFLICT (category_code) DO UPDATE SET
    name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key, display_order = EXCLUDED.display_order;

-- Kosovo, Northern Cyprus, Abkhazia + South Ossetia, Transnistria and Somaliland have fixed curated ids; Taiwan is found by ISO code.
INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note)
SELECT entity_id, category_code, 'CURATED', 'De facto group selectable on its own'
  FROM (VALUES
    ('10000000-0000-4000-8000-000000000008'::uuid, 'DE_FACTO_KOSOVO'),
    ('10000000-0000-4000-8000-000000000005'::uuid, 'DE_FACTO_NORTHERN_CYPRUS'),
    ('10000000-0000-4000-8000-00000000000e'::uuid, 'DE_FACTO_CAUCASUS'),
    ('10000000-0000-4000-8000-00000000000f'::uuid, 'DE_FACTO_CAUCASUS'),
    ('10000000-0000-4000-8000-000000000006'::uuid, 'DE_FACTO_TRANSNISTRIA'),
    ('10000000-0000-4000-8000-000000000009'::uuid, 'DE_FACTO_SOMALILAND')
  ) AS pair(entity_id, category_code)
  JOIN geo_entity e ON e.id = pair.entity_id
ON CONFLICT (geo_entity_id, category_code) DO NOTHING;

INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note)
SELECT unit.geo_entity_id, 'DE_FACTO_TAIWAN', 'CURATED', 'De facto group selectable on its own'
  FROM territorial_unit_detail unit WHERE unit.iso_3166_1_alpha2 = 'TW'
ON CONFLICT (geo_entity_id, category_code) DO NOTHING;

-- Anyone who had switched the old combined "De facto entities" option on keeps every group on.
INSERT INTO user_country_category_preference(user_id, category_code, included, updated_at)
SELECT old.user_id, grp.category_code, old.included, now()
  FROM user_country_category_preference old
  CROSS JOIN (VALUES ('DE_FACTO_KOSOVO'),('DE_FACTO_NORTHERN_CYPRUS'),('DE_FACTO_CAUCASUS'),
                     ('DE_FACTO_TAIWAN'),('DE_FACTO_TRANSNISTRIA'),('DE_FACTO_SOMALILAND')) AS grp(category_code)
 WHERE old.category_code = 'DE_FACTO_ENTITY'
ON CONFLICT (user_id, category_code) DO NOTHING;

-- Switching a category on can take an entity off the list because the category replaces it
-- (the United Kingdom is replaced by England, Scotland, Wales and Northern Ireland).
CREATE TABLE country_category_replacement (
    category_code VARCHAR(40) NOT NULL REFERENCES country_category(category_code),
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    PRIMARY KEY (category_code, geo_entity_id)
);
INSERT INTO country_category_replacement(category_code, geo_entity_id)
SELECT 'UK_CONSTITUENT_COUNTRY', unit.geo_entity_id
  FROM territorial_unit_detail unit WHERE unit.iso_3166_1_alpha2 = 'GB'
ON CONFLICT DO NOTHING;
