-- TV-1268: portable file facts may contain independently observed departure or arrival.
-- Keep existing live-landing exception and scope the new one to an explicitly affirmed file import.
ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_actual_pair;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_actual_pair CHECK (
    (actual_departure_at IS NULL AND actual_arrival_at IS NULL)
    OR (actual_departure_at IS NOT NULL AND actual_arrival_at IS NOT NULL)
    OR (actual_departure_at IS NULL AND actual_arrival_at IS NOT NULL AND actual_arrival_source = 'USER_LIVE_LANDED')
    OR (provider_code = 'TVX_IMPORT' AND (
        (actual_departure_at IS NOT NULL AND actual_arrival_at IS NULL
            AND actual_departure_source IS NOT DISTINCT FROM 'USER_AFFIRMED_FILE_TIMES')
        OR (actual_departure_at IS NULL AND actual_arrival_at IS NOT NULL
            AND actual_arrival_source IS NOT DISTINCT FROM 'USER_AFFIRMED_FILE_TIMES')
    ))
);
ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_destination_source;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_destination_source CHECK (
    actual_destination_source IS NULL OR actual_destination_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER')
    OR (provider_code = 'TVX_IMPORT' AND actual_destination_source = 'USER_AFFIRMED_FILE')
);
