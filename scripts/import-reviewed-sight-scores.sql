-- Operator-only import. Run from a directory containing the human-approved TSV.
-- A malformed row, duplicate UUID, or non-published attraction aborts the whole batch.
\set ON_ERROR_STOP on
BEGIN;
CREATE TEMP TABLE reviewed_sight_score_import (
    geo_entity_id UUID PRIMARY KEY,
    wow SMALLINT NOT NULL CHECK (wow BETWEEN 0 AND 1000),
    uniqueness SMALLINT NOT NULL CHECK (uniqueness BETWEEN 0 AND 1000),
    significance SMALLINT NOT NULL CHECK (significance BETWEEN 0 AND 1000),
    atmosphere SMALLINT NOT NULL CHECK (atmosphere BETWEEN 0 AND 1000),
    experience SMALLINT NOT NULL CHECK (experience BETWEEN 0 AND 1000),
    rationale TEXT NOT NULL CHECK (length(trim(rationale)) > 0),
    source TEXT NOT NULL CHECK (length(trim(source)) > 0),
    reviewed_on DATE NOT NULL CHECK (reviewed_on <= CURRENT_DATE),
    review_reference TEXT NOT NULL CHECK (length(trim(review_reference)) > 0)
) ON COMMIT DROP;
\copy reviewed_sight_score_import FROM 'reviewed-sight-scores.tsv' WITH (FORMAT csv, HEADER true, DELIMITER E'\t')
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM reviewed_sight_score_import) THEN
        RAISE EXCEPTION 'No reviewed scores supplied';
    END IF;
    IF EXISTS (
        SELECT 1 FROM reviewed_sight_score_import r
        WHERE NOT EXISTS (
            SELECT 1 FROM geo_entity e WHERE e.id = r.geo_entity_id
              AND e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
              AND (EXISTS (SELECT 1 FROM sight_catalog_entry sc WHERE sc.geo_entity_id = e.id AND sc.active)
                   OR EXISTS (SELECT 1 FROM place_detail pd WHERE pd.geo_entity_id = e.id AND pd.unesco_ref IS NOT NULL)
                   OR EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND st.active))
        )
    ) THEN
        RAISE EXCEPTION 'Reviewed scores must bind to active published canonical attractions';
    END IF;
END $$;
INSERT INTO sight_score (geo_entity_id, wow, uniqueness, significance, atmosphere, experience, rationale, source,
                         reviewed_on, review_reference, repository_managed)
SELECT geo_entity_id, wow, uniqueness, significance, atmosphere, experience, rationale, source,
       reviewed_on, review_reference, FALSE
FROM reviewed_sight_score_import
ON CONFLICT (geo_entity_id) DO UPDATE SET
    wow = EXCLUDED.wow, uniqueness = EXCLUDED.uniqueness, significance = EXCLUDED.significance,
    atmosphere = EXCLUDED.atmosphere, experience = EXCLUDED.experience, rationale = EXCLUDED.rationale,
    source = EXCLUDED.source, reviewed_on = EXCLUDED.reviewed_on, review_reference = EXCLUDED.review_reference, repository_managed = FALSE;
COMMIT;
