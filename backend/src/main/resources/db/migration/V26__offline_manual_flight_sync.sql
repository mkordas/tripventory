-- Allow FLIGHT_MANUAL_CREATE in the offline sync idempotency table.
ALTER TABLE sync_mutation DROP CONSTRAINT IF EXISTS ck_sync_mutation_type;
ALTER TABLE sync_mutation ADD CONSTRAINT ck_sync_mutation_type
    CHECK (mutation_type IN (
        'FLIGHT_SELECT',
        'FLIGHT_MANUAL_CREATE',
        'FLIGHT_MANUAL_CORRECTION',
        'VISIT_CREATE',
        'ROAD_TRIP_TRACK_APPEND',
        'COUNTRY_PREFERENCES_UPDATE'
    ));
