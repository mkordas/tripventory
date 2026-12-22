ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_departure_source;
ALTER TABLE flight_activity ALTER COLUMN actual_departure_source TYPE VARCHAR(32);
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_departure_source
    CHECK (actual_departure_source IS NULL OR actual_departure_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER','USER_AFFIRMED_FILE_TIMES'));

ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_arrival_source;
ALTER TABLE flight_activity ALTER COLUMN actual_arrival_source TYPE VARCHAR(32);
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_arrival_source
    CHECK (actual_arrival_source IS NULL OR actual_arrival_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER','USER_AFFIRMED_FILE_TIMES'));

ALTER TABLE flight_change_audit DROP CONSTRAINT ck_flight_audit_source;
ALTER TABLE flight_change_audit ALTER COLUMN change_source TYPE VARCHAR(32);
ALTER TABLE flight_change_audit ADD CONSTRAINT ck_flight_audit_source
    CHECK (change_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER','USER_AFFIRMED_FILE_TIMES'));

ALTER TABLE csv_import_batch ADD COLUMN file_times_confirmed_at TIMESTAMPTZ;
ALTER TABLE csv_import_batch ADD COLUMN file_times_confirmed_count INTEGER;

ALTER TABLE csv_import_row ADD COLUMN flown_confirmed_at TIMESTAMPTZ;
ALTER TABLE csv_import_row ADD COLUMN flown_confirmed_row_version BIGINT;

CREATE TABLE csv_import_flight_confirmation (
    batch_id UUID NOT NULL REFERENCES csv_import_batch(id) ON DELETE CASCADE,
    confirmation_id UUID NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    PRIMARY KEY (batch_id, confirmation_id)
);
