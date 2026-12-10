CREATE TABLE attraction_achievement (
    parent_geo_entity_id UUID NOT NULL,
    parent_entity_type VARCHAR(40) NOT NULL DEFAULT 'ATTRACTION' CHECK (parent_entity_type = 'ATTRACTION'),
    slug TEXT NOT NULL CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    published BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (parent_geo_entity_id, slug),
    FOREIGN KEY (parent_geo_entity_id, parent_entity_type) REFERENCES geo_entity(id, entity_type)
);

CREATE TABLE attraction_achievement_text (
    parent_geo_entity_id UUID NOT NULL,
    slug TEXT NOT NULL,
    language_tag TEXT NOT NULL CHECK (language_tag IN ('en', 'pl', 'de', 'es', 'fr', 'it', 'pt')),
    title TEXT NOT NULL CHECK (title ~ '[^[:space:]]'),
    criterion TEXT NOT NULL CHECK (criterion ~ '[^[:space:]]'),
    PRIMARY KEY (parent_geo_entity_id, slug, language_tag),
    FOREIGN KEY (parent_geo_entity_id, slug) REFERENCES attraction_achievement ON DELETE CASCADE
);

CREATE VIEW published_attraction_achievement AS
SELECT a.parent_geo_entity_id, a.slug
FROM attraction_achievement a
JOIN attraction_achievement_text t USING (parent_geo_entity_id, slug)
WHERE a.published
GROUP BY a.parent_geo_entity_id, a.slug
HAVING count(*) = 7;

CREATE TABLE attraction_achievement_confirmation (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    parent_geo_entity_id UUID NOT NULL,
    slug TEXT NOT NULL,
    confirmed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at TIMESTAMPTZ,
    observed_on DATE,
    observed_territory_id UUID,
    observed_territory_type VARCHAR(40) NOT NULL DEFAULT 'TERRITORIAL_UNIT'
        CHECK (observed_territory_type = 'TERRITORIAL_UNIT'),
    observed_elevation_meters INTEGER,
    UNIQUE (user_id, parent_geo_entity_id, slug),
    FOREIGN KEY (parent_geo_entity_id, slug) REFERENCES attraction_achievement,
    FOREIGN KEY (observed_territory_id, observed_territory_type) REFERENCES geo_entity(id, entity_type)
);
