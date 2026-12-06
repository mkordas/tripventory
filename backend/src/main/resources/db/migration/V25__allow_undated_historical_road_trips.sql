ALTER TABLE road_trip_entry DROP CONSTRAINT ck_road_trip_historical_dates;

ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_historical_dates CHECK (
    (capture_mode = 'HISTORICAL_CITIES' AND ((starts_on IS NULL AND ends_on IS NULL) OR (starts_on IS NOT NULL AND ends_on IS NOT NULL)) AND started_at IS NULL AND ended_at IS NULL AND status = 'COMPLETED') OR
    (capture_mode = 'GPS_RECORDING' AND starts_on IS NULL AND ends_on IS NULL AND started_at IS NOT NULL)
);
