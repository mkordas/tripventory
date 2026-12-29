#!/usr/bin/env python3
"""Generate a read-only PostgreSQL preflight for the reviewed identity migrations.

With pipefail set, pipe into psql -X -v ON_ERROR_STOP=1 against a representative
database. Only a final PREFLIGHT PASSED line together with exit 0 is a pass.
The output contains catalogue IDs and aggregate reference counts, no user IDs.
A zero count is not permission to migrate. User evidence on an identity that the
migration retires, or on a replaced achievement, makes the script fail.
"""
import csv
import hashlib
from pathlib import Path
import re
import uuid

ROOT = Path(__file__).resolve().parent
SUCCESSORS = (ROOT.parents[2] / "backend/src/main/resources/catalogue"
              / "attraction-achievement-successors.tsv")
RELATIONS = {"SAME_ENTITY", "RELATED_ONLY", "UNESCO_CANONICAL"}
SLUG = r"[a-z0-9]+(?:-[a-z0-9]+)*"


def curated_id(slug):
    # Curated loader uses raw MD5 bytes; UNESCO loader uses Java
    # nameUUIDFromBytes, which sets the version and variant bits.
    return uuid.UUID(bytes=hashlib.md5(f"TRIPVENTORY_SIGHT:{slug}".encode()).digest())


def unesco_id(ref):
    return uuid.UUID(bytes=hashlib.md5(f"UNESCO_WHC:SITE:{ref}".encode()).digest(), version=3)


def read_roster(path):
    rows = []
    seen = set()
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        if reader.fieldnames != ["curated_slug", "unesco_ref", "relation", "reason"]:
            raise ValueError("Invalid migration ledger header")
        for row in reader:
            slug, ref, relation = (row[k] for k in ("curated_slug", "unesco_ref", "relation"))
            if (not re.fullmatch(SLUG, slug)
                    or not re.fullmatch(r"[1-9][0-9]*", ref)
                    or relation not in RELATIONS
                    or not row["reason"].strip() or slug in seen):
                raise ValueError(f"Invalid migration request: {slug}")
            seen.add(slug)
            rows.append((slug, ref, relation))
    if not rows:
        raise ValueError("No pending migration requests")
    return rows


def replaced_achievements(rows, path):
    """Every reviewed predecessor of a milestone that moved to a surviving UNESCO parent."""
    owners = {f"unesco-{ref}": ref for _, ref, relation in rows if relation == "UNESCO_CANONICAL"}
    if not owners:
        return []
    with path.open(encoding="utf-8", newline="") as stream:
        edges = [((r["previous_parent_slug"], r["previous_slug"]),
                  (r["successor_parent_slug"], r["successor_slug"]))
                 for r in csv.DictReader(stream, delimiter="\t")]
    if any(not re.fullmatch(SLUG, value) for edge in edges for key in edge for value in key):
        raise ValueError("Invalid achievement successor roster")
    result = []
    for parent, ref in owners.items():
        reached = {new for _, new in edges if new[0] == parent}
        found = set()
        while reached:
            reached = {old for old, new in edges if new in reached} - found
            found |= reached
        # A re-versioned milestone of the surviving parent is not a moved one.
        result.extend((ref, *key) for key in sorted(found) if key[0] != parent)
    return result


def build_sql(path, successors=SUCCESSORS):
    rows = read_roster(path)
    values = ",\n        ".join(
        f"('{slug}', '{ref}', '{relation}', '{curated_id(slug)}'::uuid, '{unesco_id(ref)}'::uuid)"
        for slug, ref, relation in rows)
    replaced = ",\n        ".join(
        f"('{ref}', '{parent}', '{slug}', "
        f"'{unesco_id(parent[7:]) if re.fullmatch('unesco-[0-9]+', parent) else curated_id(parent)}'::uuid)"
        for ref, parent, slug in replaced_achievements(rows, successors))
    replaced_cte = "replaced(ref, parent_slug, achievement_slug, parent_id) AS (\n    " + (
        f"VALUES {replaced}" if replaced else
        "SELECT NULL::text, NULL::text, NULL::text, NULL::uuid WHERE FALSE") + "\n)"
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

WITH {replaced_cte}
SELECT r.ref, r.parent_slug, r.achievement_slug, r.parent_id, a.published,
       (SELECT count(*) FROM attraction_achievement_confirmation c
         WHERE (c.parent_geo_entity_id, c.slug) = (r.parent_id, r.achievement_slug)) AS confirmations
FROM replaced r
LEFT JOIN attraction_achievement a
  ON (a.parent_geo_entity_id, a.slug) = (r.parent_id, r.achievement_slug)
ORDER BY r.ref, r.parent_slug, r.achievement_slug;

-- Fail closed. Same references as UnescoCatalogImporter.isReferenced, including
-- its exemption for the curated sets of a related sight (Everest). Archived
-- visits and revoked confirmations count as evidence too.
DO $preflight$
DECLARE blocked text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC') THEN
        RAISE EXCEPTION 'Canonical migration not checked: no imported UNESCO catalogue in this database';
    END IF;
    {cte},
    {replaced_cte},
    retiring AS (
        SELECT DISTINCT o.slug, o.ref, t.id
        FROM owners o
        CROSS JOIN LATERAL unnest(ARRAY[expected_curated_id, expected_unesco_id,
            actual_curated_id, actual_unesco_id, detail_owner_id]) AS t(id)
        WHERE o.relation <> 'RELATED_ONLY' AND t.id IS NOT NULL
          AND t.id <> CASE o.relation WHEN 'UNESCO_CANONICAL' THEN o.expected_unesco_id
                                      ELSE o.expected_curated_id END
    ),
    evidence(subject, amount) AS (
        SELECT slug || '/' || ref || ' visits', (SELECT count(*) FROM visit_episode v WHERE v.geo_entity_id = r.id) FROM retiring r
        UNION ALL
        SELECT slug || '/' || ref || ' confirmations', (SELECT count(*) FROM attraction_achievement_confirmation c WHERE c.parent_geo_entity_id = r.id) FROM retiring r
        UNION ALL
        SELECT slug || '/' || ref || ' wants', (SELECT count(*) FROM place_want_episode w WHERE w.geo_entity_id = r.id)
            + (SELECT count(*) FROM place_want_revision w WHERE w.geo_entity_id = r.id) FROM retiring r
        UNION ALL
        SELECT slug || '/' || ref || ' collections', (SELECT count(*) FROM collection_member m JOIN collection c ON c.id = m.collection_id
            WHERE m.geo_entity_id = r.id AND (c.owner_user_id IS NOT NULL
              OR (c.system_code IS DISTINCT FROM 'WORLD_UNESCO' AND NOT EXISTS (
                  SELECT 1 FROM owners o WHERE o.relation = 'RELATED_ONLY' AND o.expected_curated_id = r.id)))) FROM retiring r
        UNION ALL
        SELECT parent_slug || '/' || achievement_slug || ' confirmations', (SELECT count(*) FROM attraction_achievement_confirmation c
            WHERE (c.parent_geo_entity_id, c.slug) = (p.parent_id, p.achievement_slug)) FROM replaced p
    )
    SELECT string_agg(subject || '=' || amount, ', ' ORDER BY subject) INTO blocked FROM evidence WHERE amount > 0;
    IF blocked IS NOT NULL THEN
        RAISE EXCEPTION 'Canonical migration blocked by existing references: %', blocked;
    END IF;
END
$preflight$;
ROLLBACK;
\\echo PREFLIGHT PASSED
"""


if __name__ == "__main__":
    print(build_sql(ROOT / "canonical-migrations.tsv"), end="")
