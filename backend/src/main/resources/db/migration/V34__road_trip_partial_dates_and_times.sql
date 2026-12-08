-- A retrospective trip may remember only a start date or only an end date, and only a start hour or only an end hour.
-- Only a complete schedule (both dates and both times) occupies a timeline interval (activity.occupied_*), as before.
ALTER TABLE road_trip_entry DROP CONSTRAINT ck_road_trip_historical_dates;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_historical_dates CHECK (
    (capture_mode = 'HISTORICAL_CITIES' AND started_at IS NULL AND ended_at IS NULL AND status = 'COMPLETED') OR
    (capture_mode = 'GPS_RECORDING' AND starts_on IS NULL AND ends_on IS NULL AND started_at IS NOT NULL)
);

ALTER TABLE road_trip_entry DROP CONSTRAINT ck_road_trip_local_times;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_local_times CHECK (
    (start_time IS NULL AND end_time IS NULL AND time_zone_id IS NULL)
    OR (capture_mode = 'HISTORICAL_CITIES' AND time_zone_id IS NOT NULL
        AND (start_time IS NOT NULL OR end_time IS NOT NULL)
        AND (start_time IS NULL OR starts_on IS NOT NULL)
        AND (end_time IS NULL OR ends_on IS NOT NULL))
);
