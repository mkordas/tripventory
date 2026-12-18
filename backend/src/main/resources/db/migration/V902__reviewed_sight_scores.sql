-- One current editorial score per canonical attraction. No historical editions or automatic promotion.
CREATE TABLE sight_score (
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
    weighted_total INTEGER GENERATED ALWAYS AS
        (30 * wow + 25 * uniqueness + 20 * significance + 15 * atmosphere + 10 * experience) STORED
);
CREATE INDEX ix_sight_score_rank ON sight_score (weighted_total DESC, geo_entity_id);

-- Rank the eligible catalogue before restricting to requested IDs.
CREATE VIEW current_sight_score AS
SELECT s.*,
       rank() OVER (ORDER BY s.weighted_total DESC) AS score_rank,
       row_number() OVER (ORDER BY s.weighted_total DESC, s.geo_entity_id) AS score_ordinal,
       count(*) OVER () AS ranked_count
FROM sight_score s
JOIN geo_entity e ON e.id = s.geo_entity_id
WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
  AND (EXISTS (SELECT 1 FROM sight_catalog_entry sc WHERE sc.geo_entity_id = e.id AND sc.active)
       OR EXISTS (SELECT 1 FROM place_detail pd WHERE pd.geo_entity_id = e.id AND pd.unesco_ref IS NOT NULL)
       OR EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND st.active));
