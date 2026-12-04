-- Historical city entry may contain an actual distance for each leg.
-- NULL means: estimate only when canonical city coordinates are available.
ALTER TABLE road_trip_city_stop
    ADD COLUMN distance_from_previous_km NUMERIC(10,2);
ALTER TABLE road_trip_city_stop
    ADD CONSTRAINT ck_road_trip_leg_distance
    CHECK (distance_from_previous_km IS NULL OR (distance_from_previous_km >= 0 AND distance_from_previous_km <= 100000));
