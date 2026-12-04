-- A territorial unit may participate in several country definitions at once.
-- This avoids forcing a political interpretation into one mutually-exclusive enum.
ALTER TABLE territorial_unit_detail
    ADD COLUMN IF NOT EXISTS center_latitude DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS center_longitude DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS map_key VARCHAR(64),
    ADD COLUMN IF NOT EXISTS flag_asset_key VARCHAR(64);

ALTER TABLE territorial_unit_detail
    ADD CONSTRAINT ck_tu_center_latitude CHECK (center_latitude IS NULL OR center_latitude BETWEEN -90 AND 90),
    ADD CONSTRAINT ck_tu_center_longitude CHECK (center_longitude IS NULL OR center_longitude BETWEEN -180 AND 180);

CREATE TABLE country_category (
    category_code VARCHAR(40) PRIMARY KEY,
    name_key VARCHAR(120) NOT NULL,
    description_key VARCHAR(120) NOT NULL,
    default_included BOOLEAN NOT NULL DEFAULT FALSE,
    display_order INTEGER NOT NULL,
    CONSTRAINT ck_country_category_code CHECK (category_code IN (
        'UN_MEMBER_STATE','UN_OBSERVER_STATE','SOVEREIGN_STATE','ISO_3166_1_ENTITY',
        'DEPENDENT_TERRITORY','DE_FACTO_ENTITY','DISPUTED_AREA','SPECIAL_AREA',
        'CROWN_DEPENDENCY','ASSOCIATED_STATE','SPECIAL_ADMINISTRATIVE_REGION'
    ))
);

INSERT INTO country_category(category_code, name_key, description_key, default_included, display_order) VALUES
    ('UN_MEMBER_STATE', 'country.category.un_member', 'country.category.un_member_desc', TRUE, 10),
    ('UN_OBSERVER_STATE', 'country.category.un_observer', 'country.category.un_observer_desc', TRUE, 20),
    ('SOVEREIGN_STATE', 'country.category.sovereign', 'country.category.sovereign_desc', FALSE, 30),
    ('ISO_3166_1_ENTITY', 'country.category.iso', 'country.category.iso_desc', FALSE, 40),
    ('DEPENDENT_TERRITORY', 'country.category.dependent', 'country.category.dependent_desc', FALSE, 50),
    ('DE_FACTO_ENTITY', 'country.category.de_facto', 'country.category.de_facto_desc', FALSE, 60),
    ('DISPUTED_AREA', 'country.category.disputed', 'country.category.disputed_desc', FALSE, 70),
    ('SPECIAL_AREA', 'country.category.special', 'country.category.special_desc', FALSE, 80),
    ('CROWN_DEPENDENCY', 'country.category.crown_dependency', 'country.category.crown_dependency_desc', FALSE, 90),
    ('ASSOCIATED_STATE', 'country.category.associated_state', 'country.category.associated_state_desc', FALSE, 100),
    ('SPECIAL_ADMINISTRATIVE_REGION', 'country.category.special_admin', 'country.category.special_admin_desc', FALSE, 110)
ON CONFLICT (category_code) DO UPDATE SET
    name_key = EXCLUDED.name_key,
    description_key = EXCLUDED.description_key,
    display_order = EXCLUDED.display_order;

CREATE TABLE geo_entity_country_category (
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id) ON DELETE CASCADE,
    category_code VARCHAR(40) NOT NULL REFERENCES country_category(category_code),
    source_code VARCHAR(60) NOT NULL,
    note VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (geo_entity_id, category_code)
);
CREATE INDEX ix_country_category_code ON geo_entity_country_category(category_code, geo_entity_id);

CREATE TABLE user_country_category_preference (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    category_code VARCHAR(40) NOT NULL REFERENCES country_category(category_code),
    included BOOLEAN NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, category_code)
);

-- Curated territories which are not ISO 3166-1 entries. They are distinct catalogue entities,
-- not assertions of international recognition. Country-category membership remains user-toggleable.
INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES
    ('10000000-0000-4000-8000-000000000004', 'TERRITORIAL_UNIT', 'Montserrat', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000005', 'TERRITORIAL_UNIT', 'Northern Cyprus', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000006', 'TERRITORIAL_UNIT', 'Transnistria', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000007', 'TERRITORIAL_UNIT', 'Saba', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000008', 'TERRITORIAL_UNIT', 'Kosovo', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000009', 'TERRITORIAL_UNIT', 'Somaliland', 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name, lifecycle_status = 'ACTIVE', updated_at = now();

INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3,
                                    center_latitude, center_longitude, map_key, flag_asset_key) VALUES
    ('10000000-0000-4000-8000-000000000004', 'DEPENDENT_TERRITORY', 'MS', 'MSR', 16.7425, -62.1874, 'MSR', NULL),
    ('10000000-0000-4000-8000-000000000005', 'DE_FACTO_ENTITY', NULL, NULL, 35.25, 33.35, 'NORTHERN_CYPRUS', 'NORTHERN_CYPRUS'),
    ('10000000-0000-4000-8000-000000000006', 'DE_FACTO_ENTITY', NULL, NULL, 47.15, 29.30, 'TRANSNISTRIA', 'TRANSNISTRIA'),
    ('10000000-0000-4000-8000-000000000007', 'SPECIAL_AREA', NULL, NULL, 17.6350, -63.2327, 'SABA', 'SABA'),
    ('10000000-0000-4000-8000-000000000008', 'DE_FACTO_ENTITY', NULL, NULL, 42.6026, 20.9030, 'KOSOVO', 'KOSOVO'),
    ('10000000-0000-4000-8000-000000000009', 'DE_FACTO_ENTITY', NULL, NULL, 9.5500, 46.2000, 'SOMALILAND', 'SOMALILAND')
ON CONFLICT (geo_entity_id) DO UPDATE SET
    unit_kind = EXCLUDED.unit_kind,
    center_latitude = COALESCE(territorial_unit_detail.center_latitude, EXCLUDED.center_latitude),
    center_longitude = COALESCE(territorial_unit_detail.center_longitude, EXCLUDED.center_longitude),
    map_key = EXCLUDED.map_key,
    flag_asset_key = EXCLUDED.flag_asset_key;

INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
SELECT md5('TRIPVENTORY_SPECIAL:' || key)::uuid, geo_entity_id, 'TRIPVENTORY_SPECIAL', key
FROM (VALUES
    ('MONTSERRAT', '10000000-0000-4000-8000-000000000004'::uuid),
    ('NORTHERN_CYPRUS', '10000000-0000-4000-8000-000000000005'::uuid),
    ('TRANSNISTRIA', '10000000-0000-4000-8000-000000000006'::uuid),
    ('SABA', '10000000-0000-4000-8000-000000000007'::uuid),
    ('KOSOVO', '10000000-0000-4000-8000-000000000008'::uuid),
    ('SOMALILAND', '10000000-0000-4000-8000-000000000009'::uuid)
) AS custom(key, geo_entity_id)
ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, last_imported_at = now();

-- Localized names for the non-ISO entities; GeoNames alternate names augment these after import.
INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
SELECT md5('TRIPVENTORY_SPECIAL_NAME:' || entity_key || ':' || lang)::uuid, entity_id, display_name, lang, 'LOCAL', 'TRIPVENTORY_SPECIAL', TRUE
FROM (VALUES
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'en','Northern Cyprus'),
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'pl','Cypr Północny'),
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'de','Nordzypern'),
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'es','Chipre del Norte'),
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'fr','Chypre du Nord'),
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'it','Cipro del Nord'),
  ('NORTHERN_CYPRUS','10000000-0000-4000-8000-000000000005'::uuid,'pt','Chipre do Norte'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'en','Transnistria'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'pl','Naddniestrze'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'de','Transnistrien'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'es','Transnistria'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'fr','Transnistrie'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'it','Transnistria'),
  ('TRANSNISTRIA','10000000-0000-4000-8000-000000000006'::uuid,'pt','Transnístria'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'en','Saba'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'pl','Saba'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'de','Saba'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'es','Saba'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'fr','Saba'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'it','Saba'),
  ('SABA','10000000-0000-4000-8000-000000000007'::uuid,'pt','Saba')
) AS localized(entity_key, entity_id, lang, display_name)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, language_tag = EXCLUDED.language_tag, is_preferred_name = EXCLUDED.is_preferred_name;

-- Names are kept on one canonical entity so switching app language never duplicates a country.
INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
SELECT md5('TRIPVENTORY_SPECIAL_NAME:' || entity_key || ':' || lang)::uuid, entity_id, display_name, lang, 'LOCAL', 'TRIPVENTORY_SPECIAL', TRUE
FROM (VALUES
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'en','Montserrat'),
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'pl','Montserrat'),
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'de','Montserrat'),
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'es','Montserrat'),
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'fr','Montserrat'),
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'it','Montserrat'),
  ('MONTSERRAT','10000000-0000-4000-8000-000000000004'::uuid,'pt','Montserrat'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'en','Kosovo'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'pl','Kosowo'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'de','Kosovo'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'es','Kosovo'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'fr','Kosovo'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'it','Kosovo'),
  ('KOSOVO','10000000-0000-4000-8000-000000000008'::uuid,'pt','Kosovo'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'en','Somaliland'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'pl','Somaliland'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'de','Somaliland'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'es','Somaliland'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'fr','Somaliland'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'it','Somaliland'),
  ('SOMALILAND','10000000-0000-4000-8000-000000000009'::uuid,'pt','Somaliland')
) AS localized(entity_key, entity_id, lang, display_name)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, language_tag = EXCLUDED.language_tag, is_preferred_name = EXCLUDED.is_preferred_name;

-- Map centres are also available before the full GeoNames dump is loaded.
INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
SELECT md5('TRIPVENTORY_SPECIAL_MAP:' || geo_entity_id::text)::uuid, geo_entity_id, 'MAP_CENTER',
       ST_SetSRID(ST_Point(lon, lat), 4326), 'TRIPVENTORY_SPECIAL'
FROM (VALUES
    ('10000000-0000-4000-8000-000000000004'::uuid, -62.1874::double precision, 16.7425::double precision),
    ('10000000-0000-4000-8000-000000000005'::uuid, 33.35::double precision, 35.25::double precision),
    ('10000000-0000-4000-8000-000000000006'::uuid, 29.30::double precision, 47.15::double precision),
    ('10000000-0000-4000-8000-000000000007'::uuid, -63.2327::double precision, 17.6350::double precision),
    ('10000000-0000-4000-8000-000000000008'::uuid, 20.9030::double precision, 42.6026::double precision),
    ('10000000-0000-4000-8000-000000000009'::uuid, 46.20::double precision, 9.55::double precision)
) AS points(geo_entity_id, lon, lat)
ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom, source_code = EXCLUDED.source_code;

INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note) VALUES
    ('10000000-0000-4000-8000-000000000004', 'ISO_3166_1_ENTITY', 'ISO_3166_1', 'Montserrat has ISO 3166-1 code MS'),
    ('10000000-0000-4000-8000-000000000004', 'DEPENDENT_TERRITORY', 'CURATED', 'British Overseas Territory'),
    ('10000000-0000-4000-8000-000000000005', 'DE_FACTO_ENTITY', 'CURATED', 'Administered by the Turkish Cypriot authorities; not an ISO 3166-1 entry'),
    ('10000000-0000-4000-8000-000000000005', 'DISPUTED_AREA', 'CURATED', 'Status and recognition are disputed'),
    ('10000000-0000-4000-8000-000000000006', 'DE_FACTO_ENTITY', 'CURATED', 'De facto administered territory within internationally recognised Moldova'),
    ('10000000-0000-4000-8000-000000000006', 'DISPUTED_AREA', 'CURATED', 'Status and recognition are disputed'),
    ('10000000-0000-4000-8000-000000000007', 'SPECIAL_AREA', 'CURATED', 'Special municipality of the Netherlands; not a sovereign state'),
    ('10000000-0000-4000-8000-000000000008', 'DE_FACTO_ENTITY', 'CURATED', 'Partially recognised state; no ISO 3166-1 code'),
    ('10000000-0000-4000-8000-000000000008', 'DISPUTED_AREA', 'CURATED', 'Recognition is not universal'),
    ('10000000-0000-4000-8000-000000000009', 'DE_FACTO_ENTITY', 'CURATED', 'Self-declared state without broad international recognition')
ON CONFLICT (geo_entity_id, category_code) DO UPDATE SET source_code = EXCLUDED.source_code, note = EXCLUDED.note;

-- Explicit containment supports visited-country inference from city and attraction visits.
INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
SELECT md5('TRIPVENTORY_SPECIAL_REL:' || parent.id::text || ':' || child.id::text)::uuid,
       parent.id, child.id, 'CONTAINS', 'TRIPVENTORY_SPECIAL'
  FROM (VALUES
    ('NLD','10000000-0000-4000-8000-000000000007'::uuid),
    ('CYP','10000000-0000-4000-8000-000000000005'::uuid),
    ('MDA','10000000-0000-4000-8000-000000000006'::uuid)
  ) AS pair(parent_iso3, child_id)
  JOIN territorial_unit_detail parent_detail ON parent_detail.iso_3166_1_alpha3 = pair.parent_iso3
  JOIN geo_entity parent ON parent.id = parent_detail.geo_entity_id
  JOIN geo_entity child ON child.id = pair.child_id
ON CONFLICT DO NOTHING;
