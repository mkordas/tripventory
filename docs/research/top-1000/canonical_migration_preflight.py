#!/usr/bin/env python3
"""Generate a read-only PostgreSQL preflight for the pending identity migrations.

Pipe into psql -X -v ON_ERROR_STOP=1 against a representative database.
The output contains catalogue IDs and aggregate reference counts, no user IDs.
This is diagnostic only: a zero count is not permission to migrate.
"""
import csv
import hashlib
from pathlib import Path
import re
import uuid

ROOT = Path(__file__).resolve().parent


def requested_values(path):
    rows = []
    seen = set()
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        if reader.fieldnames != ["curated_slug", "unesco_ref", "relation", "reason"]:
            raise ValueError("Invalid migration ledger header")
        for row in reader:
            slug, ref, relation = (row[k] for k in ("curated_slug", "unesco_ref", "relation"))
            if (not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", slug)
                    or not re.fullmatch(r"[1-9][0-9]*", ref)
                    or relation not in {"SAME_ENTITY", "RELATED_ONLY"}
                    or not row["reason"].strip() or slug in seen):
                raise ValueError(f"Invalid migration request: {slug}")
            seen.add(slug)
            # Curated loader uses raw MD5 bytes; UNESCO loader uses Java
            # nameUUIDFromBytes, which sets the version and variant bits.
            curated = uuid.UUID(bytes=hashlib.md5(f"TRIPVENTORY_SIGHT:{slug}".encode()).digest())
            unesco = uuid.UUID(bytes=hashlib.md5(f"UNESCO_WHC:SITE:{ref}".encode()).digest(), version=3)
            rows.append(f"('{slug}', '{ref}', '{relation}', '{curated}'::uuid, '{unesco}'::uuid)")
    if not rows:
        raise ValueError("No pending migration requests")
    return ",\n        ".join(rows)


def build_sql(path):
    values = requested_values(path)
    cte = f"""WITH requested(slug, ref, relation, expected_curated_id, expected_unesco_id) AS (
    VALUES {values}
), owners AS (
    SELECT r.*, c.geo_entity_id AS actual_curated_id,
           u.geo_entity_id AS actual_unesco_id, p.geo_entity_id AS detail_owner_id
    FROM requested r
    LEFT JOIN geo_entity_external_id c
      ON c.source_code = 'TRIPVENTORY_CURATED_SIGHT' AND c.external_id = r.slug
    LEFT JOIN geo_entity_external_id u
      ON u.source_code = 'UNESCO_WHC' AND u.external_id = r.ref
    LEFT JOIN place_detail p ON p.unesco_ref = r.ref
)"""
    return f"""\\set ON_ERROR_STOP on
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '30s';
{cte}
SELECT slug, ref, relation, expected_curated_id, actual_curated_id,
       expected_unesco_id, actual_unesco_id, detail_owner_id,
       c.lifecycle_status AS curated_status, u.lifecycle_status AS unesco_status
FROM owners o
LEFT JOIN geo_entity c ON c.id = o.actual_curated_id
LEFT JOIN geo_entity u ON u.id = o.actual_unesco_id
ORDER BY ref, slug;

{cte},
targets AS (
    SELECT DISTINCT id
    FROM owners
    CROSS JOIN LATERAL unnest(ARRAY[expected_curated_id, expected_unesco_id,
        actual_curated_id, actual_unesco_id, detail_owner_id]) AS t(id)
    WHERE id IS NOT NULL
),
target_array AS (
    SELECT array_agg(id ORDER BY id)::text AS ids FROM targets
),
ref_columns AS (
    -- Find all direct foreign keys to the canonical ID, and indirect
    -- achievement foreign keys whose parent ID is part of the key.
    SELECT DISTINCT n.nspname AS schema_name, t.relname AS table_name,
           a.attname AS column_name
    FROM pg_constraint k
    JOIN pg_class t ON t.oid = k.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    CROSS JOIN LATERAL unnest(k.conkey, k.confkey) AS keys(src, dst)
    JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = keys.src
    JOIN pg_attribute b ON b.attrelid = k.confrelid AND b.attnum = keys.dst
    WHERE k.contype = 'f' AND a.atttypid = 'uuid'::regtype
      AND ((k.confrelid = 'geo_entity'::regclass AND b.attname = 'id')
           OR (k.confrelid = 'attraction_achievement'::regclass
               AND b.attname = 'parent_geo_entity_id'))
    UNION
    -- Catch conventional UUID references without a declared FK as well.
    SELECT n.nspname, t.relname, a.attname
    FROM pg_class t
    JOIN pg_namespace n ON n.oid = t.relnamespace
    JOIN pg_attribute a ON a.attrelid = t.oid
    WHERE n.nspname = current_schema() AND t.relkind IN ('r', 'p')
      AND a.attnum > 0 AND NOT a.attisdropped AND a.atttypid = 'uuid'::regtype
      AND (a.attname IN ('entity_id', 'geo_entity_id', 'parent_geo_entity_id', 'observed_territory_id')
           OR right(a.attname, 14) = '_geo_entity_id')
)
SELECT format(
    'SELECT %L AS ref_table, %L AS ref_column, %I AS entity_id, count(*) AS references FROM %I.%I WHERE %I = ANY (%L::uuid[]) GROUP BY %I ORDER BY %I',
    schema_name || '.' || table_name, column_name, column_name,
    schema_name, table_name, column_name, ids, column_name, column_name)
FROM ref_columns CROSS JOIN target_array
ORDER BY schema_name, table_name, column_name
\\gexec
ROLLBACK;
"""


if __name__ == "__main__":
    print(build_sql(ROOT / "pending-canonical-migrations.tsv"), end="")
