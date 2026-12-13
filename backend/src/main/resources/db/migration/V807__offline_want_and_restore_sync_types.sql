-- TV-807: allow offline Want intent mutations and Trash restore operations in sync_mutation.
ALTER TABLE sync_mutation DROP CONSTRAINT IF EXISTS ck_sync_mutation_type;
ALTER TABLE sync_mutation ADD CONSTRAINT ck_sync_mutation_type
    CHECK (mutation_type IN (
        'FLIGHT_SELECT',
        'FLIGHT_MANUAL_CREATE',
        'FLIGHT_MANUAL_CORRECTION',
        'VISIT_CREATE',
        'ROAD_TRIP_TRACK_APPEND',
        'COUNTRY_PREFERENCES_UPDATE',
        'TRIP_HISTORICAL_UPSERT',
        'VISIT_UPDATE',
        'ACTIVITY_SOFT_DELETE',
        'ACTIVITY_RESTORE',
        'COLLECTION_MEMBER_TOGGLE',
        'WANT_MUTATE'
    ));
