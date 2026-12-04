-- Additional independent country definitions requested by users.
ALTER TABLE country_category DROP CONSTRAINT ck_country_category_code;
ALTER TABLE country_category ADD CONSTRAINT ck_country_category_code CHECK (category_code IN (
    'UN_MEMBER_STATE','UN_OBSERVER_STATE','SOVEREIGN_STATE','ISO_3166_1_ENTITY',
    'UK_CONSTITUENT_COUNTRY','ISO_EXPANDED','DEPENDENT_TERRITORY','DE_FACTO_ENTITY','DISPUTED_AREA','SPECIAL_AREA',
    'CROWN_DEPENDENCY','ASSOCIATED_STATE','SPECIAL_ADMINISTRATIVE_REGION'
));

INSERT INTO country_category(category_code, name_key, description_key, default_included, display_order) VALUES
    ('UK_CONSTITUENT_COUNTRY', 'country.category.uk_constituent', 'country.category.uk_constituent_desc', FALSE, 15),
    ('ISO_EXPANDED', 'country.category.iso_expanded', 'country.category.iso_expanded_desc', FALSE, 45)
ON CONFLICT (category_code) DO UPDATE SET
    name_key = EXCLUDED.name_key,
    description_key = EXCLUDED.description_key,
    display_order = EXCLUDED.display_order;

-- A user may decide whether a city visit in Western Sahara (for example Dakhla) is enough
-- to count the territory. A city stop is an explicit visit; a route passing through without
-- a stop is never a visit. Default is to count a recorded city visit.
CREATE TABLE user_country_counting_options (
    user_id UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    count_western_sahara_city_visits BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Curated units which expand ISO composite entries or represent the four UK constituent parts.
INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES
    ('10000000-0000-4000-8000-00000000000a', 'TERRITORIAL_UNIT', 'England', 'ACTIVE'),
    ('10000000-0000-4000-8000-00000000000b', 'TERRITORIAL_UNIT', 'Scotland', 'ACTIVE'),
    ('10000000-0000-4000-8000-00000000000c', 'TERRITORIAL_UNIT', 'Wales', 'ACTIVE'),
    ('10000000-0000-4000-8000-00000000000d', 'TERRITORIAL_UNIT', 'Northern Ireland', 'ACTIVE'),
    ('10000000-0000-4000-8000-00000000000e', 'TERRITORIAL_UNIT', 'Abkhazia', 'ACTIVE'),
    ('10000000-0000-4000-8000-00000000000f', 'TERRITORIAL_UNIT', 'South Ossetia', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000011', 'TERRITORIAL_UNIT', 'Bonaire', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000012', 'TERRITORIAL_UNIT', 'Sint Eustatius', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000013', 'TERRITORIAL_UNIT', 'Alderney', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000014', 'TERRITORIAL_UNIT', 'Sark', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000015', 'TERRITORIAL_UNIT', 'Ascension Island', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000016', 'TERRITORIAL_UNIT', 'Tristan da Cunha', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000017', 'TERRITORIAL_UNIT', 'Svalbard', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000018', 'TERRITORIAL_UNIT', 'Jan Mayen', 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name, lifecycle_status = 'ACTIVE', updated_at = now();

INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, center_latitude, center_longitude, map_key, flag_asset_key) VALUES
    ('10000000-0000-4000-8000-00000000000a', 'OTHER', 52.35, -1.70, 'ENGLAND', 'ENGLAND'),
    ('10000000-0000-4000-8000-00000000000b', 'OTHER', 56.50, -4.20, 'SCOTLAND', 'SCOTLAND'),
    ('10000000-0000-4000-8000-00000000000c', 'OTHER', 52.30, -3.70, 'WALES', 'WALES'),
    ('10000000-0000-4000-8000-00000000000d', 'OTHER', 54.60, -6.70, 'NORTHERN_IRELAND', 'NORTHERN_IRELAND'),
    ('10000000-0000-4000-8000-00000000000e', 'DE_FACTO_ENTITY', 43.00, 41.00, 'ABKHAZIA', 'ABKHAZIA'),
    ('10000000-0000-4000-8000-00000000000f', 'DE_FACTO_ENTITY', 42.25, 43.97, 'SOUTH_OSSETIA', 'SOUTH_OSSETIA'),
    ('10000000-0000-4000-8000-000000000011', 'OTHER', 12.16, -68.28, 'BONAIRE', 'BONAIRE'),
    ('10000000-0000-4000-8000-000000000012', 'OTHER', 17.49, -62.98, 'SINT_EUSTATIUS', 'SINT_EUSTATIUS'),
    ('10000000-0000-4000-8000-000000000013', 'OTHER', 49.71, -2.20, 'ALDERNEY', 'GUERNSEY'),
    ('10000000-0000-4000-8000-000000000014', 'OTHER', 49.43, -2.36, 'SARK', 'GUERNSEY'),
    ('10000000-0000-4000-8000-000000000015', 'OTHER', -7.95, -14.36, 'ASCENSION_ISLAND', 'SAINT_HELENA'),
    ('10000000-0000-4000-8000-000000000016', 'OTHER', -37.10, -12.28, 'TRISTAN_DA_CUNHA', 'SAINT_HELENA'),
    ('10000000-0000-4000-8000-000000000017', 'OTHER', 78.20, 15.60, 'SVALBARD', 'NORWAY'),
    ('10000000-0000-4000-8000-000000000018', 'OTHER', 70.99, -8.53, 'JAN_MAYEN', 'NORWAY')
ON CONFLICT (geo_entity_id) DO UPDATE SET
    unit_kind = EXCLUDED.unit_kind,
    center_latitude = EXCLUDED.center_latitude,
    center_longitude = EXCLUDED.center_longitude,
    map_key = EXCLUDED.map_key,
    flag_asset_key = EXCLUDED.flag_asset_key;

-- Western Sahara is already an ISO 3166-1 entry (EH). Reuse it if GeoNames was imported earlier,
-- otherwise seed a stable canonical entity which the GeoNames importer will reuse by ISO code.
DO $$
DECLARE
    western_sahara_id UUID;
BEGIN
    SELECT geo_entity_id INTO western_sahara_id
      FROM territorial_unit_detail
     WHERE iso_3166_1_alpha2 = 'EH'
     LIMIT 1;

    IF western_sahara_id IS NULL THEN
        western_sahara_id := '10000000-0000-4000-8000-000000000010'::uuid;
        INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
        VALUES (western_sahara_id, 'TERRITORIAL_UNIT', 'Western Sahara', 'ACTIVE')
        ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name, lifecycle_status = 'ACTIVE';
        INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3,
                                            center_latitude, center_longitude, map_key, flag_asset_key)
        VALUES (western_sahara_id, 'DISPUTED_AREA', 'EH', 'ESH', 24.50, -13.00, 'ESH', 'WESTERN_SAHARA')
        ON CONFLICT (geo_entity_id) DO UPDATE SET unit_kind = EXCLUDED.unit_kind,
            center_latitude = EXCLUDED.center_latitude, center_longitude = EXCLUDED.center_longitude,
            map_key = EXCLUDED.map_key, flag_asset_key = EXCLUDED.flag_asset_key;
    ELSE
        UPDATE territorial_unit_detail
           SET unit_kind = 'DISPUTED_AREA', center_latitude = COALESCE(center_latitude, 24.50),
               center_longitude = COALESCE(center_longitude, -13.00), map_key = 'ESH', flag_asset_key = 'WESTERN_SAHARA'
         WHERE geo_entity_id = western_sahara_id;
    END IF;

    UPDATE geo_entity SET canonical_name = 'Western Sahara', lifecycle_status = 'ACTIVE', updated_at = now()
     WHERE id = western_sahara_id;

    INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
    SELECT md5('TRIPVENTORY_WESTERN_SAHARA_NAME:' || lang)::uuid, western_sahara_id, display_name, lang, 'LOCAL', 'TRIPVENTORY_SPECIAL', TRUE
      FROM (VALUES
        ('en','Western Sahara'),('pl','Sahara Zachodnia'),('de','Westsahara'),('es','Sáhara Occidental'),
        ('fr','Sahara occidental'),('it','Sahara Occidentale'),('pt','Saara Ocidental')
      ) AS names(lang, display_name)
    ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, name = EXCLUDED.name,
        language_tag = EXCLUDED.language_tag, is_preferred_name = EXCLUDED.is_preferred_name;

    INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
    VALUES (md5('TRIPVENTORY_WESTERN_SAHARA_MAP')::uuid, western_sahara_id, 'MAP_CENTER',
            ST_SetSRID(ST_Point(-13.00, 24.50), 4326), 'TRIPVENTORY_SPECIAL')
    ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, geom = EXCLUDED.geom;

    INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note) VALUES
        (western_sahara_id, 'ISO_3166_1_ENTITY', 'ISO_3166_1', 'ISO 3166-1 alpha-2 EH'),
        (western_sahara_id, 'DISPUTED_AREA', 'CURATED', 'UN-listed Non-Self-Governing Territory; final status unresolved')
    ON CONFLICT (geo_entity_id, category_code) DO UPDATE SET source_code = EXCLUDED.source_code, note = EXCLUDED.note;

    INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
    VALUES (md5('TRIPVENTORY_SPECIAL:WESTERN_SAHARA')::uuid, western_sahara_id, 'TRIPVENTORY_SPECIAL', 'WESTERN_SAHARA')
    ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, last_imported_at = now();
END $$;

-- Country-category membership is intentionally multi-label and may overlap.
INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note) VALUES
    ('10000000-0000-4000-8000-00000000000a', 'UK_CONSTITUENT_COUNTRY', 'CURATED', 'Constituent part of the United Kingdom'),
    ('10000000-0000-4000-8000-00000000000b', 'UK_CONSTITUENT_COUNTRY', 'CURATED', 'Constituent part of the United Kingdom'),
    ('10000000-0000-4000-8000-00000000000c', 'UK_CONSTITUENT_COUNTRY', 'CURATED', 'Constituent part of the United Kingdom'),
    ('10000000-0000-4000-8000-00000000000d', 'UK_CONSTITUENT_COUNTRY', 'CURATED', 'Constituent part of the United Kingdom'),
    ('10000000-0000-4000-8000-00000000000e', 'DE_FACTO_ENTITY', 'CURATED', 'De facto administered by Abkhaz authorities; international status disputed'),
    ('10000000-0000-4000-8000-00000000000e', 'DISPUTED_AREA', 'CURATED', 'Internationally recognised as part of Georgia by most states'),
    ('10000000-0000-4000-8000-00000000000f', 'DE_FACTO_ENTITY', 'CURATED', 'De facto administered by South Ossetian authorities; international status disputed'),
    ('10000000-0000-4000-8000-00000000000f', 'DISPUTED_AREA', 'CURATED', 'Internationally recognised as part of Georgia by most states'),
    ('10000000-0000-4000-8000-000000000011', 'ISO_EXPANDED', 'CURATED', 'Expanded from the composite ISO entity BQ'),
    ('10000000-0000-4000-8000-000000000012', 'ISO_EXPANDED', 'CURATED', 'Expanded from the composite ISO entity BQ'),
    ('10000000-0000-4000-8000-000000000013', 'ISO_EXPANDED', 'CURATED', 'Expanded from the Bailiwick of Guernsey ISO entity GG'),
    ('10000000-0000-4000-8000-000000000014', 'ISO_EXPANDED', 'CURATED', 'Expanded from the Bailiwick of Guernsey ISO entity GG'),
    ('10000000-0000-4000-8000-000000000015', 'ISO_EXPANDED', 'CURATED', 'Expanded from the composite ISO entity SH'),
    ('10000000-0000-4000-8000-000000000016', 'ISO_EXPANDED', 'CURATED', 'Expanded from the composite ISO entity SH'),
    ('10000000-0000-4000-8000-000000000017', 'ISO_EXPANDED', 'CURATED', 'Expanded from the composite ISO entity SJ'),
    ('10000000-0000-4000-8000-000000000018', 'ISO_EXPANDED', 'CURATED', 'Expanded from the composite ISO entity SJ'),
    ('10000000-0000-4000-8000-000000000007', 'ISO_EXPANDED', 'CURATED', 'Saba is one of the three island territories grouped under ISO entity BQ')
ON CONFLICT (geo_entity_id, category_code) DO UPDATE SET source_code = EXCLUDED.source_code, note = EXCLUDED.note;

-- Stable source IDs make re-imports idempotent and allow GeoNames places to resolve to these units.
INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
SELECT md5('TRIPVENTORY_SPECIAL:' || custom.key)::uuid, custom.geo_entity_id, 'TRIPVENTORY_SPECIAL', custom.key
FROM (VALUES
    ('ENGLAND', '10000000-0000-4000-8000-00000000000a'::uuid),
    ('SCOTLAND', '10000000-0000-4000-8000-00000000000b'::uuid),
    ('WALES', '10000000-0000-4000-8000-00000000000c'::uuid),
    ('NORTHERN_IRELAND', '10000000-0000-4000-8000-00000000000d'::uuid),
    ('ABKHAZIA', '10000000-0000-4000-8000-00000000000e'::uuid),
    ('SOUTH_OSSETIA', '10000000-0000-4000-8000-00000000000f'::uuid),
    ('BONAIRE', '10000000-0000-4000-8000-000000000011'::uuid),
    ('SINT_EUSTATIUS', '10000000-0000-4000-8000-000000000012'::uuid),
    ('ALDERNEY', '10000000-0000-4000-8000-000000000013'::uuid),
    ('SARK', '10000000-0000-4000-8000-000000000014'::uuid),
    ('ASCENSION_ISLAND', '10000000-0000-4000-8000-000000000015'::uuid),
    ('TRISTAN_DA_CUNHA', '10000000-0000-4000-8000-000000000016'::uuid),
    ('SVALBARD', '10000000-0000-4000-8000-000000000017'::uuid),
    ('JAN_MAYEN', '10000000-0000-4000-8000-000000000018'::uuid)
) AS custom(key, geo_entity_id)
ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, last_imported_at = now();

-- Localized names for the curated entities not provided as GeoNames ISO countries.
INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
SELECT md5('TRIPVENTORY_EXPANDED_NAME:' || entity_key || ':' || lang)::uuid, entity_id, display_name, lang, 'LOCAL', 'TRIPVENTORY_SPECIAL', TRUE
FROM (VALUES
 ('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'en','England'),('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'pl','Anglia'),('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'de','England'),('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'es','Inglaterra'),('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'fr','Angleterre'),('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'it','Inghilterra'),('ENGLAND','10000000-0000-4000-8000-00000000000a'::uuid,'pt','Inglaterra'),
 ('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'en','Scotland'),('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'pl','Szkocja'),('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'de','Schottland'),('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'es','Escocia'),('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'fr','Écosse'),('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'it','Scozia'),('SCOTLAND','10000000-0000-4000-8000-00000000000b'::uuid,'pt','Escócia'),
 ('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'en','Wales'),('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'pl','Walia'),('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'de','Wales'),('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'es','Gales'),('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'fr','Pays de Galles'),('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'it','Galles'),('WALES','10000000-0000-4000-8000-00000000000c'::uuid,'pt','País de Gales'),
 ('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'en','Northern Ireland'),('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'pl','Irlandia Północna'),('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'de','Nordirland'),('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'es','Irlanda del Norte'),('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'fr','Irlande du Nord'),('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'it','Irlanda del Nord'),('NORTHERN_IRELAND','10000000-0000-4000-8000-00000000000d'::uuid,'pt','Irlanda do Norte'),
 ('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'en','Abkhazia'),('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'pl','Abchazja'),('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'de','Abchasien'),('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'es','Abjasia'),('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'fr','Abkhazie'),('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'it','Abkhazia'),('ABKHAZIA','10000000-0000-4000-8000-00000000000e'::uuid,'pt','Abecásia'),
 ('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'en','South Ossetia'),('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'pl','Osetia Południowa'),('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'de','Südossetien'),('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'es','Osetia del Sur'),('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'fr','Ossétie du Sud'),('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'it','Ossezia del Sud'),('SOUTH_OSSETIA','10000000-0000-4000-8000-00000000000f'::uuid,'pt','Ossétia do Sul'),
 ('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'en','Bonaire'),('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'pl','Bonaire'),('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'de','Bonaire'),('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'es','Bonaire'),('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'fr','Bonaire'),('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'it','Bonaire'),('BONAIRE','10000000-0000-4000-8000-000000000011'::uuid,'pt','Bonaire'),
 ('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'en','Sint Eustatius'),('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'pl','Sint Eustatius'),('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'de','Sint Eustatius'),('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'es','San Eustaquio'),('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'fr','Saint-Eustache'),('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'it','Sint Eustatius'),('SINT_EUSTATIUS','10000000-0000-4000-8000-000000000012'::uuid,'pt','Santo Eustáquio'),
 ('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'en','Alderney'),('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'pl','Alderney'),('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'de','Alderney'),('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'es','Alderney'),('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'fr','Aurigny'),('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'it','Alderney'),('ALDERNEY','10000000-0000-4000-8000-000000000013'::uuid,'pt','Alderney'),
 ('SARK','10000000-0000-4000-8000-000000000014'::uuid,'en','Sark'),('SARK','10000000-0000-4000-8000-000000000014'::uuid,'pl','Sark'),('SARK','10000000-0000-4000-8000-000000000014'::uuid,'de','Sark'),('SARK','10000000-0000-4000-8000-000000000014'::uuid,'es','Sark'),('SARK','10000000-0000-4000-8000-000000000014'::uuid,'fr','Sercq'),('SARK','10000000-0000-4000-8000-000000000014'::uuid,'it','Sark'),('SARK','10000000-0000-4000-8000-000000000014'::uuid,'pt','Sark'),
 ('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'en','Ascension Island'),('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'pl','Wyspa Wniebowstąpienia'),('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'de','Ascension'),('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'es','Isla Ascensión'),('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'fr','Île de l’Ascension'),('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'it','Isola di Ascensione'),('ASCENSION_ISLAND','10000000-0000-4000-8000-000000000015'::uuid,'pt','Ilha de Ascensão'),
 ('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'en','Tristan da Cunha'),('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'pl','Tristan da Cunha'),('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'de','Tristan da Cunha'),('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'es','Tristán de Acuña'),('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'fr','Tristan da Cunha'),('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'it','Tristan da Cunha'),('TRISTAN_DA_CUNHA','10000000-0000-4000-8000-000000000016'::uuid,'pt','Tristão da Cunha'),
 ('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'en','Svalbard'),('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'pl','Svalbard'),('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'de','Spitzbergen'),('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'es','Svalbard'),('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'fr','Svalbard'),('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'it','Svalbard'),('SVALBARD','10000000-0000-4000-8000-000000000017'::uuid,'pt','Svalbard'),
 ('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'en','Jan Mayen'),('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'pl','Jan Mayen'),('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'de','Jan Mayen'),('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'es','Jan Mayen'),('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'fr','Jan Mayen'),('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'it','Jan Mayen'),('JAN_MAYEN','10000000-0000-4000-8000-000000000018'::uuid,'pt','Jan Mayen')
) AS localized(entity_key, entity_id, lang, display_name)
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, language_tag = EXCLUDED.language_tag, is_preferred_name = EXCLUDED.is_preferred_name;

INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
SELECT md5('TRIPVENTORY_EXPANDED_MAP:' || entity_id::text)::uuid, entity_id, 'MAP_CENTER',
       ST_SetSRID(ST_Point(lon, lat), 4326), 'TRIPVENTORY_SPECIAL'
FROM (VALUES
 ('10000000-0000-4000-8000-00000000000a'::uuid,-1.70::double precision,52.35::double precision),
 ('10000000-0000-4000-8000-00000000000b'::uuid,-4.20::double precision,56.50::double precision),
 ('10000000-0000-4000-8000-00000000000c'::uuid,-3.70::double precision,52.30::double precision),
 ('10000000-0000-4000-8000-00000000000d'::uuid,-6.70::double precision,54.60::double precision),
 ('10000000-0000-4000-8000-00000000000e'::uuid,41.00::double precision,43.00::double precision),
 ('10000000-0000-4000-8000-00000000000f'::uuid,43.97::double precision,42.25::double precision),
 ('10000000-0000-4000-8000-000000000011'::uuid,-68.28::double precision,12.16::double precision),
 ('10000000-0000-4000-8000-000000000012'::uuid,-62.98::double precision,17.49::double precision),
 ('10000000-0000-4000-8000-000000000013'::uuid,-2.20::double precision,49.71::double precision),
 ('10000000-0000-4000-8000-000000000014'::uuid,-2.36::double precision,49.43::double precision),
 ('10000000-0000-4000-8000-000000000015'::uuid,-14.36::double precision,-7.95::double precision),
 ('10000000-0000-4000-8000-000000000016'::uuid,-12.28::double precision,-37.10::double precision),
 ('10000000-0000-4000-8000-000000000017'::uuid,15.60::double precision,78.20::double precision),
 ('10000000-0000-4000-8000-000000000018'::uuid,-8.53::double precision,70.99::double precision)
) AS points(entity_id, lon, lat)
ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom, source_code = EXCLUDED.source_code;

-- The UK itself remains one UN and ISO entry; these four subunits are separately selectable.
-- Crown Dependencies are not part of the UK. GG, JE and IM continue to be imported as ISO entities.
-- These relations make city visits flow to both the constituent country and the wider sovereign country.
INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
SELECT md5('TRIPVENTORY_EXPANDED_REL:' || parent.id::text || ':' || child.id::text)::uuid,
       parent.id, child.id, 'CONTAINS', 'TRIPVENTORY_SPECIAL'
FROM (VALUES
    ('GBR','10000000-0000-4000-8000-00000000000a'::uuid),
    ('GBR','10000000-0000-4000-8000-00000000000b'::uuid),
    ('GBR','10000000-0000-4000-8000-00000000000c'::uuid),
    ('GBR','10000000-0000-4000-8000-00000000000d'::uuid),
    ('GEO','10000000-0000-4000-8000-00000000000e'::uuid),
    ('GEO','10000000-0000-4000-8000-00000000000f'::uuid),
    ('BES','10000000-0000-4000-8000-000000000011'::uuid),
    ('BES','10000000-0000-4000-8000-000000000012'::uuid),
    ('GGY','10000000-0000-4000-8000-000000000013'::uuid),
    ('GGY','10000000-0000-4000-8000-000000000014'::uuid),
    ('SHN','10000000-0000-4000-8000-000000000015'::uuid),
    ('SHN','10000000-0000-4000-8000-000000000016'::uuid),
    ('SJM','10000000-0000-4000-8000-000000000017'::uuid),
    ('SJM','10000000-0000-4000-8000-000000000018'::uuid)
) AS pair(parent_iso3, child_id)
JOIN territorial_unit_detail parent_detail ON parent_detail.iso_3166_1_alpha3 = pair.parent_iso3
JOIN geo_entity parent ON parent.id = parent_detail.geo_entity_id
JOIN geo_entity child ON child.id = pair.child_id
ON CONFLICT DO NOTHING;

-- ISO code EH resolves to this entity; city Dakhla is linked by GeoNames as a populated place in EH.
-- With the user option disabled, the country counter requires a direct territorial visit rather than a city stop.
