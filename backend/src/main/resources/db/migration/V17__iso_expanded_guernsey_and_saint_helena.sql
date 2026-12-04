-- Complete ISO Expanded splits for the Bailiwick of Guernsey and Saint Helena group.
-- These children are additional travel-counting units; the composite ISO entities remain intact.

INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES
    ('10000000-0000-4000-8000-000000000019', 'TERRITORIAL_UNIT', 'Guernsey', 'ACTIVE'),
    ('10000000-0000-4000-8000-00000000001a', 'TERRITORIAL_UNIT', 'Saint Helena', 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name, lifecycle_status = 'ACTIVE', updated_at = now();

INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, center_latitude, center_longitude, map_key, flag_asset_key) VALUES
    ('10000000-0000-4000-8000-000000000019', 'OTHER', 49.454, -2.576, 'GUERNSEY_ISLAND', 'GUERNSEY'),
    ('10000000-0000-4000-8000-00000000001a', 'OTHER', -15.965, -5.708, 'SAINT_HELENA_ISLAND', 'SAINT_HELENA')
ON CONFLICT (geo_entity_id) DO UPDATE SET
    unit_kind = EXCLUDED.unit_kind, center_latitude = EXCLUDED.center_latitude,
    center_longitude = EXCLUDED.center_longitude, map_key = EXCLUDED.map_key,
    flag_asset_key = EXCLUDED.flag_asset_key;

INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note) VALUES
    ('10000000-0000-4000-8000-000000000019', 'ISO_EXPANDED', 'CURATED', 'Guernsey island, separated from the ISO Bailiwick of Guernsey entry GG'),
    ('10000000-0000-4000-8000-00000000001a', 'ISO_EXPANDED', 'CURATED', 'Saint Helena island, separated from the composite ISO entry SH')
ON CONFLICT (geo_entity_id, category_code) DO UPDATE SET source_code = EXCLUDED.source_code, note = EXCLUDED.note;

INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
SELECT md5('TRIPVENTORY_SPECIAL:' || key)::uuid, geo_entity_id, 'TRIPVENTORY_SPECIAL', key
FROM (VALUES
    ('GUERNSEY_ISLAND', '10000000-0000-4000-8000-000000000019'::uuid),
    ('SAINT_HELENA_ISLAND', '10000000-0000-4000-8000-00000000001a'::uuid)
) AS custom(key, geo_entity_id)
ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, last_imported_at = now();

INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
SELECT md5('TRIPVENTORY_ISO_EXPANDED_NAME:' || entity_key || ':' || lang)::uuid, entity_id, display_name, lang, 'LOCAL', 'TRIPVENTORY_SPECIAL', TRUE
FROM (VALUES
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'en','Guernsey'),
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'pl','Guernsey'),
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'de','Guernsey'),
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'es','Guernsey'),
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'fr','Guernesey'),
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'it','Guernsey'),
 ('GUERNSEY_ISLAND','10000000-0000-4000-8000-000000000019'::uuid,'pt','Guernsey'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'en','Saint Helena'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'pl','Wyspa Świętej Heleny'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'de','St. Helena'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'es','Santa Elena'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'fr','Sainte-Hélène'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'it','Sant’Elena'),
 ('SAINT_HELENA_ISLAND','10000000-0000-4000-8000-00000000001a'::uuid,'pt','Santa Helena')
) AS localized(entity_key, entity_id, lang, display_name)
ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, name = EXCLUDED.name,
    language_tag = EXCLUDED.language_tag, is_preferred_name = EXCLUDED.is_preferred_name;

INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
SELECT md5('TRIPVENTORY_ISO_EXPANDED_MAP:' || entity_id::text)::uuid, entity_id, 'MAP_CENTER',
       ST_SetSRID(ST_Point(lon, lat), 4326), 'TRIPVENTORY_SPECIAL'
FROM (VALUES
 ('10000000-0000-4000-8000-000000000019'::uuid, -2.576::double precision, 49.454::double precision),
 ('10000000-0000-4000-8000-00000000001a'::uuid, -5.708::double precision, -15.965::double precision)
) AS points(entity_id, lon, lat)
ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom, source_code = EXCLUDED.source_code;

INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
SELECT md5('TRIPVENTORY_ISO_EXPANDED_REL:' || parent.id::text || ':' || child.id::text)::uuid,
       parent.id, child.id, 'CONTAINS', 'TRIPVENTORY_SPECIAL'
FROM (VALUES
    ('GGY','10000000-0000-4000-8000-000000000019'::uuid),
    ('SHN','10000000-0000-4000-8000-00000000001a'::uuid)
) AS pair(parent_iso3, child_id)
JOIN territorial_unit_detail parent_detail ON parent_detail.iso_3166_1_alpha3 = pair.parent_iso3
JOIN geo_entity parent ON parent.id = parent_detail.geo_entity_id
JOIN geo_entity child ON child.id = pair.child_id
ON CONFLICT DO NOTHING;

-- Alderney and Sark have distinct territorial flags; the composite GG row keeps Guernsey's flag.
UPDATE territorial_unit_detail SET flag_asset_key = 'ALDERNEY' WHERE map_key = 'ALDERNEY';
UPDATE territorial_unit_detail SET flag_asset_key = 'SARK' WHERE map_key = 'SARK';
