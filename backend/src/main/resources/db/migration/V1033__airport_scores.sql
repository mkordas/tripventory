-- One current repository-managed airport score. Airport and attraction rankings stay separate.
CREATE TABLE airport_score (
    geo_entity_id UUID PRIMARY KEY REFERENCES geo_entity(id),
    wow SMALLINT NOT NULL CHECK (wow BETWEEN 0 AND 1000),
    uniqueness SMALLINT NOT NULL CHECK (uniqueness BETWEEN 0 AND 1000),
    significance SMALLINT NOT NULL CHECK (significance BETWEEN 0 AND 1000),
    atmosphere SMALLINT NOT NULL CHECK (atmosphere BETWEEN 0 AND 1000),
    experience SMALLINT NOT NULL CHECK (experience BETWEEN 0 AND 1000),
    rationale TEXT NOT NULL CHECK (length(trim(rationale)) > 0),
    source TEXT NOT NULL CHECK (length(trim(source)) > 0),
    reviewed_on DATE NOT NULL,
    review_reference TEXT NOT NULL CHECK (length(trim(review_reference)) > 0),
    repository_managed BOOLEAN DEFAULT FALSE,
    weighted_total INTEGER GENERATED ALWAYS AS
        (30 * wow + 25 * uniqueness + 20 * significance + 15 * atmosphere + 10 * experience) STORED
);
CREATE INDEX ix_airport_score_rank ON airport_score (weighted_total DESC, geo_entity_id);

CREATE VIEW current_airport_score AS
SELECT s.geo_entity_id, s.wow, s.uniqueness, s.significance, s.atmosphere, s.experience,
       s.rationale, s.source, s.reviewed_on, s.review_reference, s.weighted_total,
       rank() OVER (ORDER BY s.weighted_total DESC) AS score_rank,
       row_number() OVER (ORDER BY s.weighted_total DESC, s.geo_entity_id) AS score_ordinal,
       count(*) OVER () AS ranked_count
FROM airport_score s
JOIN geo_entity e ON e.id = s.geo_entity_id
WHERE e.entity_type = 'AIRPORT' AND e.lifecycle_status = 'ACTIVE'
  AND s.repository_managed IS TRUE;
