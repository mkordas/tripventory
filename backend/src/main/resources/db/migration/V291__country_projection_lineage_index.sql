CREATE INDEX ix_geo_identifier_lineage_airport
    ON geo_entity_identifier (geo_entity_id, valid_from DESC NULLS LAST)
    INCLUDE (valid_to, identifier_value)
    WHERE identifier_type = 'IATA_LINEAGE';
