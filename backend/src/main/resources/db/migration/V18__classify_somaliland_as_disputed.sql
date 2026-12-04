-- Somaliland has a de facto administration and a disputed independence/status.
-- Keep these as overlapping user-selectable definitions, not mutually exclusive labels.
INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note)
VALUES (
    '10000000-0000-4000-8000-000000000009',
    'DISPUTED_AREA',
    'CURATED',
    'Self-declared independence; sovereignty is disputed and Somalia claims the territory'
)
ON CONFLICT (geo_entity_id, category_code) DO UPDATE
SET source_code = EXCLUDED.source_code, note = EXCLUDED.note;

-- Use bundled flag artwork for the Crown Dependencies so these flags render consistently
-- even on platforms without regional-subdivision emoji glyph support.
UPDATE territorial_unit_detail
   SET flag_asset_key = CASE iso_3166_1_alpha2
       WHEN 'GG' THEN 'GUERNSEY'
       WHEN 'JE' THEN 'JERSEY'
       WHEN 'IM' THEN 'ISLE_OF_MAN'
       ELSE flag_asset_key
   END
 WHERE iso_3166_1_alpha2 IN ('GG', 'JE', 'IM');
