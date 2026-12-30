-- V1288 already introduced legacy demo leg_dates; V1268 introduced the canonical time_meta.
-- Keep the old migration unchanged. Backfill once, never overwrite a canonical time.
-- Retain the old column until old revisions are drained; new code writes only time_meta.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM travel_journey_leg
        WHERE leg_dates IS NOT NULL AND time_meta IS NULL
          AND (jsonb_typeof(leg_dates) IS DISTINCT FROM 'object'
               OR jsonb_typeof(leg_dates->'startsOn') IS DISTINCT FROM 'string'
               -- PostgreSQL's date cast accepts relative/locale-dependent text
               -- such as 'today'. Never preserve that as a canonical ISO string.
               OR leg_dates->>'startsOn' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
               OR (leg_dates ? 'endsOn' AND jsonb_typeof(leg_dates->'endsOn') NOT IN ('string', 'null'))
               OR (leg_dates->>'endsOn' IS NOT NULL AND leg_dates->>'endsOn' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$')
               OR (leg_dates ? 'approximate' AND jsonb_typeof(leg_dates->'approximate') IS DISTINCT FROM 'boolean')
               OR COALESCE(leg_dates->>'semantics', 'POINT') NOT IN ('POINT','WINDOW','DURATION','UNSPECIFIED')
               OR (leg_dates->>'startsOn')::date IS NULL
               OR (leg_dates->>'endsOn')::date < (leg_dates->>'startsOn')::date
               OR (COALESCE(leg_dates->>'semantics', 'POINT') = 'POINT'
                   AND (leg_dates->>'endsOn')::date <> (leg_dates->>'startsOn')::date))
    ) THEN
        RAISE EXCEPTION 'Invalid legacy journey leg dates; reconcile before migrating';
    END IF;
END $$;

UPDATE travel_journey_leg
SET time_meta = jsonb_strip_nulls(jsonb_build_object(
    'precision', CASE
        WHEN leg_dates->>'endsOn' IS NULL AND COALESCE(leg_dates->>'semantics', 'POINT') <> 'POINT' THEN 'OPEN_ENDED'
        WHEN leg_dates->>'endsOn' IS NULL OR leg_dates->>'endsOn' = leg_dates->>'startsOn' THEN 'EXACT_DAY'
        ELSE 'DATE_RANGE'
    END,
    'semantics', COALESCE(leg_dates->>'semantics', 'POINT'),
    'startsOn', leg_dates->>'startsOn',
    'endsOn', CASE WHEN leg_dates->>'endsOn' IS NOT NULL THEN leg_dates->>'endsOn'
        WHEN COALESCE(leg_dates->>'semantics', 'POINT') = 'POINT' THEN leg_dates->>'startsOn'
        ELSE NULL END,
    'approximate', COALESCE((leg_dates->>'approximate')::boolean, false)
))
WHERE leg_dates IS NOT NULL AND time_meta IS NULL;
