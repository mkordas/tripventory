-- TV-211 (OD-01, FP-03, RV-01): propagation is a read-time projection, never persisted as synthetic visits.

-- ATTRACTION -> CITY propagates only through an official municipal boundary edge.
ALTER TABLE geo_entity_relationship DROP CONSTRAINT ck_geo_relationship_type;
ALTER TABLE geo_entity_relationship ADD CONSTRAINT ck_geo_relationship_type
    CHECK (relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN','WITHIN_CITY_BOUNDARY'));
ALTER TABLE visit_propagation_rule DROP CONSTRAINT ck_visit_propagation_relationship;
ALTER TABLE visit_propagation_rule ADD CONSTRAINT ck_visit_propagation_relationship
    CHECK (relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN','WITHIN_CITY_BOUNDARY'));

-- Optional explicit country-side selection for a transboundary sight a user visited.
CREATE TABLE visit_episode_country_scope (
    visit_episode_id UUID NOT NULL REFERENCES visit_episode(id) ON DELETE CASCADE,
    country_geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (visit_episode_id, country_geo_entity_id)
);
CREATE INDEX ix_visit_episode_country_scope_country ON visit_episode_country_scope(country_geo_entity_id);

-- Retire legacy write-time synthetic rows. Rows a user annotated (notes) are kept: they carry user content.
UPDATE visit_episode child SET parent_episode_id = NULL
 WHERE parent_episode_id IN (SELECT id FROM visit_episode WHERE source = 'DERIVED_PROPAGATION' AND notes IS NULL);
-- Detach them from their stay group first so they stop occupying ux_visit_user_entity_stay_group.
UPDATE visit_episode SET stay_group_id = NULL WHERE source = 'DERIVED_PROPAGATION' AND notes IS NULL;
UPDATE activity a SET status = 'SOFT_DELETED', deleted_at = now(), updated_at = now()
 WHERE a.activity_type = 'VISIT' AND a.deleted_at IS NULL
   AND EXISTS (SELECT 1 FROM visit_episode v
                WHERE v.activity_id = a.id AND v.source = 'DERIVED_PROPAGATION' AND v.notes IS NULL);
