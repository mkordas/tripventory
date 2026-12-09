-- TV-040: rows the user removed from an import (even when invalid) must stay removed across review resets.
ALTER TABLE csv_import_row ADD COLUMN skipped_invalid BOOLEAN NOT NULL DEFAULT FALSE;
