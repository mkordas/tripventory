-- TV-252: staged CSV rows can be DATE_ONLY (no clock time, RV-02) and a batch remembers which export layout it came from.
ALTER TABLE csv_import_batch ADD COLUMN source_schema VARCHAR(20) NOT NULL DEFAULT 'NATIVE';
ALTER TABLE csv_import_batch ADD CONSTRAINT ck_csv_batch_source_schema
    CHECK (source_schema IN ('NATIVE','MYFLIGHTRADAR24','OPENFLIGHTS'));
ALTER TABLE csv_import_row ADD COLUMN time_precision VARCHAR(16) NOT NULL DEFAULT 'EXACT_INSTANT';
ALTER TABLE csv_import_row ADD COLUMN departure_date DATE;
ALTER TABLE csv_import_row ADD COLUMN arrival_date DATE;
ALTER TABLE csv_import_row ADD CONSTRAINT ck_csv_row_time_precision CHECK (
    (time_precision = 'EXACT_INSTANT' AND departure_date IS NULL AND arrival_date IS NULL)
    OR (time_precision = 'DATE_ONLY' AND departure_local IS NULL AND departure_at IS NULL AND arrival_local IS NULL AND arrival_at IS NULL));
