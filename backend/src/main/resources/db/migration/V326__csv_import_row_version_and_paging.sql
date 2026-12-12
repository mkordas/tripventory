-- TV-326: per-row version for compact row pages (TV-356/TV-357 send it back as rowVersion) and an index for paging by row number.
ALTER TABLE csv_import_row ADD COLUMN row_version BIGINT NOT NULL DEFAULT 0;
CREATE INDEX ix_csv_import_row_batch_state_number ON csv_import_row (batch_id, row_state, row_number);
