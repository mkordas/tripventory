ALTER TABLE sync_mutation DROP CONSTRAINT ck_sync_mutation_type;
ALTER TABLE sync_mutation ADD CONSTRAINT ck_sync_mutation_type
    CHECK (mutation_type IN ('FLIGHT_SELECT','FLIGHT_MANUAL_CORRECTION','VISIT_CREATE','ROAD_TRIP_TRACK_APPEND'));
