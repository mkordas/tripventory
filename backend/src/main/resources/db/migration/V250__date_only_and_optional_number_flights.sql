-- TV-250 (RV-02, E5): historical flights may have no flight number and only a calendar date (DATE_ONLY).
-- DATE_ONLY rows never invent a clock time: scheduled_* local/zone/offset/instant stay NULL and the activity
-- occupies no timeline window (occupied_* = NULL), so they cannot create fabricated overlaps.

ALTER TABLE flight_activity ALTER COLUMN flight_number DROP NOT NULL;

ALTER TABLE flight_activity ADD COLUMN time_precision VARCHAR(20) NOT NULL DEFAULT 'EXACT_INSTANT';
ALTER TABLE flight_activity ADD COLUMN scheduled_departure_date DATE;
ALTER TABLE flight_activity ADD COLUMN scheduled_arrival_date DATE;

ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_schedule_order;
ALTER TABLE flight_activity
    ALTER COLUMN scheduled_departure_local DROP NOT NULL,
    ALTER COLUMN scheduled_departure_zone DROP NOT NULL,
    ALTER COLUMN scheduled_departure_offset DROP NOT NULL,
    ALTER COLUMN scheduled_departure_at DROP NOT NULL,
    ALTER COLUMN scheduled_arrival_local DROP NOT NULL,
    ALTER COLUMN scheduled_arrival_zone DROP NOT NULL,
    ALTER COLUMN scheduled_arrival_offset DROP NOT NULL,
    ALTER COLUMN scheduled_arrival_at DROP NOT NULL;

ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_time_precision CHECK (
    (time_precision = 'EXACT_INSTANT'
        AND scheduled_departure_local IS NOT NULL AND scheduled_departure_zone IS NOT NULL
        AND scheduled_departure_offset IS NOT NULL AND scheduled_departure_at IS NOT NULL
        AND scheduled_arrival_local IS NOT NULL AND scheduled_arrival_zone IS NOT NULL
        AND scheduled_arrival_offset IS NOT NULL AND scheduled_arrival_at IS NOT NULL
        AND scheduled_departure_at < scheduled_arrival_at
        AND scheduled_departure_date IS NULL AND scheduled_arrival_date IS NULL)
    OR
    (time_precision = 'DATE_ONLY'
        AND scheduled_departure_local IS NULL AND scheduled_departure_zone IS NULL
        AND scheduled_departure_offset IS NULL AND scheduled_departure_at IS NULL
        AND scheduled_arrival_local IS NULL AND scheduled_arrival_zone IS NULL
        AND scheduled_arrival_offset IS NULL AND scheduled_arrival_at IS NULL
        AND actual_departure_local IS NULL AND actual_departure_at IS NULL
        AND actual_arrival_local IS NULL AND actual_arrival_at IS NULL AND actual_destination_airport_id IS NULL
        AND scheduled_departure_date IS NOT NULL AND scheduled_arrival_date IS NOT NULL
        AND scheduled_departure_date <= scheduled_arrival_date
        AND flight_status = 'COMPLETED')
);
