-- A parent visit may only ever belong to the same account as its child episode.
ALTER TABLE visit_episode ADD CONSTRAINT uq_visit_episode_id_user UNIQUE (id, user_id);
ALTER TABLE visit_episode DROP CONSTRAINT fk_visit_parent;
ALTER TABLE visit_episode ADD CONSTRAINT fk_visit_parent_owner
    FOREIGN KEY (parent_episode_id, user_id) REFERENCES visit_episode(id, user_id) ON DELETE CASCADE;

ALTER TABLE visit_episode DROP CONSTRAINT ck_visit_source;
ALTER TABLE visit_episode ADD CONSTRAINT ck_visit_source
    CHECK (source IN ('MANUAL_USER','CSV_IMPORT','ROAD_TRIP_CONFIRMATION','DERIVED_PROPAGATION'));
