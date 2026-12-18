-- TV-223: preserve full historical IATA source citations, including official URLs.
-- Existing short source codes remain valid; no identifiers or date windows change.
ALTER TABLE geo_entity_identifier ALTER COLUMN source_code TYPE TEXT;
