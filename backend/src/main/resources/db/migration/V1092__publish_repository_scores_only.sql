-- Publish only repository-managed editorial scores in the official ranking.
CREATE OR REPLACE VIEW current_sight_score AS
SELECT s.*,
       rank() OVER (ORDER BY s.weighted_total DESC) AS score_rank,
       row_number() OVER (ORDER BY s.weighted_total DESC, s.geo_entity_id) AS score_ordinal,
       count(*) OVER () AS ranked_count
FROM sight_score s
JOIN geo_entity e ON e.id = s.geo_entity_id
WHERE e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
  AND s.repository_managed IS TRUE
  AND (EXISTS (SELECT 1 FROM sight_catalog_entry sc WHERE sc.geo_entity_id = e.id AND sc.active)
       OR EXISTS (SELECT 1 FROM place_detail pd WHERE pd.geo_entity_id = e.id AND pd.unesco_ref IS NOT NULL)
       OR EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND st.active));