-- 1. Add user-configurable option to count integral overseas territories toward their sovereign state
--    (default FALSE): e.g. French DROMs (GLP/MTQ/GUF/REU/MYT) + Saint Martin (MAF) -> FRA,
--    Caribbean Netherlands (BES / Bonaire / Sint Eustatius / Saba) -> NLD, Åland (ALA) -> FIN,
--    Svalbard & Jan Mayen (SJM) -> NOR. Non-integral OCTs/territories (St Barthélemy BLM, PYF, NCL,
--    ABW, CUW, SXM, GRL, FRO, PRI, BOTs) are never linked to a sovereign parent.
ALTER TABLE user_country_counting_options
    ADD COLUMN IF NOT EXISTS count_integral_overseas_in_sovereign BOOLEAN NOT NULL DEFAULT FALSE;

-- 2. Remove the inconsistent direct NLD -> SABA edge from V14 so Saba follows the exact same
--    BES -> NLD (toggle-controlled) rule as Bonaire and Sint Eustatius.
DELETE FROM geo_entity_relationship
 WHERE source_code = 'TRIPVENTORY_SPECIAL'
   AND child_geo_entity_id = '10000000-0000-4000-8000-000000000007'::uuid
   AND parent_geo_entity_id IN (
       SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'NLD'
   );
