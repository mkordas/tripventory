-- Standalone catalogue membership is independent of ranked sets. Retain the
-- last reviewed text and membership history when an attraction is withdrawn.
CREATE TABLE standalone_sight (
    geo_entity_id UUID PRIMARY KEY REFERENCES geo_entity(id),
    active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE standalone_sight_text (
    geo_entity_id UUID NOT NULL REFERENCES standalone_sight(geo_entity_id),
    language_tag TEXT NOT NULL CHECK (language_tag IN ('en', 'pl', 'de', 'es', 'fr', 'it', 'pt')),
    short_description TEXT NOT NULL CHECK (short_description ~ '[^[:space:]]'),
    PRIMARY KEY (geo_entity_id, language_tag)
);
