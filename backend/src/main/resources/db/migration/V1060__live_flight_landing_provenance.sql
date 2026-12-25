-- TV-1060: live flight landing provenance (USER_LIVE_LANDED) and arrival-only actual timestamp when completing
-- a PLANNED segment from an explicit "I've landed" tap (docs/architecture/LIVE_MOMENTS.md).

ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_arrival_source;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_arrival_source
    CHECK (actual_arrival_source IS NULL OR actual_arrival_source IN (
        'PROVIDER', 'CSV_IMPORT', 'MANUAL_USER', 'USER_AFFIRMED_FILE_TIMES', 'USER_LIVE_LANDED'
    ));

ALTER TABLE flight_change_audit DROP CONSTRAINT ck_flight_audit_source;
ALTER TABLE flight_change_audit ADD CONSTRAINT ck_flight_audit_source
    CHECK (change_source IN (
        'PROVIDER', 'CSV_IMPORT', 'MANUAL_USER', 'USER_AFFIRMED_FILE_TIMES', 'USER_LIVE_LANDED'
    ));

ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_actual_pair;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_actual_pair CHECK (
    (actual_departure_at IS NULL AND actual_arrival_at IS NULL)
    OR (actual_departure_at IS NOT NULL AND actual_arrival_at IS NOT NULL)
    OR (actual_departure_at IS NULL AND actual_arrival_at IS NOT NULL AND actual_arrival_source = 'USER_LIVE_LANDED')
);
