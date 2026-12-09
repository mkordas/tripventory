-- TV-223: dated IATA code lineage. Rows are seeded from catalogue/airport-historical-codes.tsv into geo_entity_identifier
-- (identifier_type 'IATA_LINEAGE', valid_from/valid_to inclusive, source_code = citation); this migration only adds the lookup.
CREATE INDEX ix_geo_identifier_lineage ON geo_entity_identifier(upper(identifier_value))
    WHERE identifier_type = 'IATA_LINEAGE';

-- The IATA code an airport carried on a given local date: its dated lineage row when one covers the date,
-- otherwise the current code (NULL for closed airports without one).
CREATE FUNCTION airport_iata_on(p_airport_id UUID, p_on DATE) RETURNS TEXT
LANGUAGE sql STABLE AS $$
    SELECT COALESCE(
        (SELECT upper(i.identifier_value)
           FROM geo_entity_identifier i
          WHERE i.geo_entity_id = p_airport_id AND i.identifier_type = 'IATA_LINEAGE'
            AND (i.valid_from IS NULL OR i.valid_from <= p_on) AND (i.valid_to IS NULL OR i.valid_to >= p_on)
          ORDER BY i.valid_from DESC NULLS LAST LIMIT 1),
        (SELECT btrim(a.current_iata_code) FROM airport_detail a WHERE a.geo_entity_id = p_airport_id))
$$;
