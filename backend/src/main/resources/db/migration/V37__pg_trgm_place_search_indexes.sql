-- TV-206: prefix-first two-stage place search. Stage 1 (exact/prefix) uses the btree
-- text_pattern_ops indexes; stage 2 (substring) uses the trigram GIN indexes.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX IF NOT EXISTS idx_geo_entity_canonical_name_prefix
    ON geo_entity (lower(canonical_name) text_pattern_ops);
CREATE INDEX IF NOT EXISTS idx_geo_entity_canonical_name_trgm
    ON geo_entity USING gin (canonical_name gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_geo_entity_name_prefix
    ON geo_entity_name (lower(name) text_pattern_ops);
CREATE INDEX IF NOT EXISTS idx_geo_entity_name_trgm
    ON geo_entity_name USING gin (name gin_trgm_ops);
