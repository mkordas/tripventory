-- A historical route waypoint remains its canonical city/airport; a separately
-- reviewed attraction may be the single visit credited for that occurrence.
ALTER TABLE road_trip_city_stop
    ADD COLUMN visit_geo_entity_id UUID REFERENCES geo_entity(id),
    ADD CONSTRAINT ck_road_trip_visit_target_not_transit
        CHECK (visit_geo_entity_id IS NULL OR (NOT is_transit AND visit_geo_entity_id <> city_geo_entity_id));

-- No historical backfill: null retains the existing town-only interpretation.

-- Candidate-scoped footprint queries must not scan unrelated trip stops.
CREATE INDEX idx_road_trip_stop_visit_target
    ON road_trip_city_stop (user_id, visit_geo_entity_id)
    WHERE visit_geo_entity_id IS NOT NULL;
