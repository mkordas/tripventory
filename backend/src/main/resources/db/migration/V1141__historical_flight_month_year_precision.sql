-- TV-1141: extend authoritative historical flights with MONTH and YEAR precision.
-- MONTH/YEAR rows store an explicit closed departure span (departure_span_start..departure_span_end)
-- with NULL exact dates, clock times, zones, offsets, and occupied intervals, so no synthetic day or time is ever persisted.

ALTER TABLE flight_activity ADD COLUMN departure_span_start DATE;
ALTER TABLE flight_activity ADD COLUMN departure_span_end DATE;

ALTER TABLE flight_activity DROP CONSTRAINT ck_flight_time_precision;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_time_precision CHECK (
    (time_precision = 'EXACT_INSTANT'
        AND scheduled_departure_local IS NOT NULL AND scheduled_departure_zone IS NOT NULL
        AND scheduled_departure_offset IS NOT NULL AND scheduled_departure_at IS NOT NULL
        AND scheduled_arrival_local IS NOT NULL AND scheduled_arrival_zone IS NOT NULL
        AND scheduled_arrival_offset IS NOT NULL AND scheduled_arrival_at IS NOT NULL
        AND scheduled_departure_at < scheduled_arrival_at
        AND scheduled_departure_date IS NULL AND scheduled_arrival_date IS NULL
        AND departure_span_start IS NULL AND departure_span_end IS NULL)
    OR
    (time_precision = 'DATE_ONLY'
        AND scheduled_departure_local IS NULL AND scheduled_departure_zone IS NULL
        AND scheduled_departure_offset IS NULL AND scheduled_departure_at IS NULL
        AND scheduled_arrival_local IS NULL AND scheduled_arrival_zone IS NULL
        AND scheduled_arrival_offset IS NULL AND scheduled_arrival_at IS NULL
        AND actual_departure_local IS NULL AND actual_departure_at IS NULL
        AND actual_arrival_local IS NULL AND actual_arrival_at IS NULL
        AND scheduled_departure_date IS NOT NULL AND scheduled_arrival_date IS NOT NULL
        AND scheduled_departure_date <= scheduled_arrival_date
        AND departure_span_start IS NULL AND departure_span_end IS NULL
        AND (
            (flight_status = 'COMPLETED' AND actual_destination_airport_id IS NULL)
            OR (flight_status = 'DIVERTED' AND actual_destination_airport_id IS NOT NULL AND actual_destination_airport_id <> destination_airport_id)
        ))
    OR
    (time_precision = 'MONTH'
        AND scheduled_departure_local IS NULL AND scheduled_departure_zone IS NULL
        AND scheduled_departure_offset IS NULL AND scheduled_departure_at IS NULL
        AND scheduled_arrival_local IS NULL AND scheduled_arrival_zone IS NULL
        AND scheduled_arrival_offset IS NULL AND scheduled_arrival_at IS NULL
        AND actual_departure_local IS NULL AND actual_departure_at IS NULL
        AND actual_arrival_local IS NULL AND actual_arrival_at IS NULL
        AND scheduled_departure_date IS NULL AND scheduled_arrival_date IS NULL
        AND departure_span_start IS NOT NULL AND departure_span_end IS NOT NULL
        AND departure_span_start <= departure_span_end
        AND EXTRACT(YEAR FROM departure_span_start) = EXTRACT(YEAR FROM departure_span_end)
        AND EXTRACT(MONTH FROM departure_span_start) = EXTRACT(MONTH FROM departure_span_end)
        AND EXTRACT(DAY FROM departure_span_start) = 1
        AND EXTRACT(MONTH FROM (departure_span_end + 1)) <> EXTRACT(MONTH FROM departure_span_end)
        AND (
            (flight_status = 'COMPLETED' AND actual_destination_airport_id IS NULL)
            OR (flight_status = 'DIVERTED' AND actual_destination_airport_id IS NOT NULL AND actual_destination_airport_id <> destination_airport_id)
        ))
    OR
    (time_precision = 'YEAR'
        AND scheduled_departure_local IS NULL AND scheduled_departure_zone IS NULL
        AND scheduled_departure_offset IS NULL AND scheduled_departure_at IS NULL
        AND scheduled_arrival_local IS NULL AND scheduled_arrival_zone IS NULL
        AND scheduled_arrival_offset IS NULL AND scheduled_arrival_at IS NULL
        AND actual_departure_local IS NULL AND actual_departure_at IS NULL
        AND actual_arrival_local IS NULL AND actual_arrival_at IS NULL
        AND scheduled_departure_date IS NULL AND scheduled_arrival_date IS NULL
        AND departure_span_start IS NOT NULL AND departure_span_end IS NOT NULL
        AND EXTRACT(YEAR FROM departure_span_start) = EXTRACT(YEAR FROM departure_span_end)
        AND EXTRACT(MONTH FROM departure_span_start) = 1 AND EXTRACT(DAY FROM departure_span_start) = 1
        AND EXTRACT(MONTH FROM departure_span_end) = 12 AND EXTRACT(DAY FROM departure_span_end) = 31
        AND (
            (flight_status = 'COMPLETED' AND actual_destination_airport_id IS NULL)
            OR (flight_status = 'DIVERTED' AND actual_destination_airport_id IS NOT NULL AND actual_destination_airport_id <> destination_airport_id)
        ))
);

-- Allow staged CSV import rows to carry unambiguous MONTH/YEAR spans without fabricating exact days or clock times.
ALTER TABLE csv_import_row ADD COLUMN departure_span_start DATE;
ALTER TABLE csv_import_row ADD COLUMN departure_span_end DATE;

ALTER TABLE csv_import_row DROP CONSTRAINT ck_csv_row_time_precision;
ALTER TABLE csv_import_row ADD CONSTRAINT ck_csv_row_time_precision CHECK (
    (time_precision = 'EXACT_INSTANT' AND departure_date IS NULL AND arrival_date IS NULL
        AND departure_span_start IS NULL AND departure_span_end IS NULL)
    OR (time_precision = 'DATE_ONLY' AND departure_local IS NULL AND departure_at IS NULL
        AND arrival_local IS NULL AND arrival_at IS NULL
        AND departure_span_start IS NULL AND departure_span_end IS NULL)
    OR (time_precision IN ('MONTH', 'YEAR') AND departure_local IS NULL AND departure_at IS NULL
        AND arrival_local IS NULL AND arrival_at IS NULL
        AND departure_date IS NULL AND arrival_date IS NULL)
);
