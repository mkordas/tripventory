ALTER TABLE csv_import_row DROP CONSTRAINT ck_csv_row_state;
ALTER TABLE csv_import_row ADD CONSTRAINT ck_csv_row_state
    CHECK (row_state IN ('READY','INVALID','DUPLICATE','REQUIRES_REVIEW','SKIPPED','COMMITTED'));
-- Duplicate upload detection is serialized by the per-user app_user row lock in the service.
-- Avoid adding a uniqueness constraint here so existing installations with historical duplicates
-- can migrate without data loss.
