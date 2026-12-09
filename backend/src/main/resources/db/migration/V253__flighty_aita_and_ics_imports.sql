-- TV-253: Flighty & App in the Air CSV adapters plus RFC-5545 .ics flight import with mandatory passenger confirmation.
ALTER TABLE csv_import_batch DROP CONSTRAINT ck_csv_batch_source_schema;
ALTER TABLE csv_import_batch ADD CONSTRAINT ck_csv_batch_source_schema
    CHECK (source_schema IN ('NATIVE','MYFLIGHTRADAR24','OPENFLIGHTS','FLIGHTY','APP_IN_THE_AIR','ICS'));

ALTER TABLE csv_import_batch ADD COLUMN requires_passenger_confirmation BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE csv_import_batch ADD COLUMN passenger_confirmed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE csv_import_batch ADD COLUMN passenger_confirmed_at TIMESTAMPTZ;
ALTER TABLE csv_import_batch ADD COLUMN passenger_confirmed_name VARCHAR(120);

ALTER TABLE csv_import_row ADD COLUMN passenger_hint VARCHAR(200);
ALTER TABLE csv_import_row DROP CONSTRAINT ck_csv_row_number;
ALTER TABLE csv_import_row ADD CONSTRAINT ck_csv_row_number CHECK (row_number >= 1);
