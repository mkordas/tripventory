-- Optional local clock times for retrospective road trips. With times, the trip occupies a UTC interval on the user's
-- timeline (activity.occupied_start_at/end_at) and must not overlap other activities; without them it stays date-only.
ALTER TABLE road_trip_entry
    ADD COLUMN start_time TIME,
    ADD COLUMN end_time TIME,
    ADD COLUMN time_zone_id TEXT,
    ADD CONSTRAINT ck_road_trip_local_times CHECK (
        (start_time IS NULL AND end_time IS NULL AND time_zone_id IS NULL)
        OR (capture_mode = 'HISTORICAL_CITIES' AND starts_on IS NOT NULL AND ends_on IS NOT NULL
            AND start_time IS NOT NULL AND end_time IS NOT NULL AND time_zone_id IS NOT NULL)
    );
