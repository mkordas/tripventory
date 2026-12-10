-- TV-273: covering indexes so Logbook / Footprint / Overview reads stay index-only per user (O(U), no seq scans).
CREATE INDEX IF NOT EXISTS ix_activity_user_live_id ON activity(user_id, id)
    WHERE deleted_at IS NULL AND status NOT IN ('SOFT_DELETED', 'CANCELLED', 'PLANNED');

CREATE INDEX IF NOT EXISTS ix_flight_user_activity_cover ON flight_activity(user_id, activity_id)
    INCLUDE (origin_airport_id, destination_airport_id, flight_number, scheduled_departure_date, scheduled_arrival_date);

CREATE INDEX IF NOT EXISTS ix_visit_user_activity_cover ON visit_episode(user_id, activity_id)
    INCLUDE (geo_entity_id, starts_on, ends_on, date_precision, source);

CREATE INDEX IF NOT EXISTS ix_road_trip_user_activity_cover ON road_trip_entry(user_id, activity_id)
    INCLUDE (title, starts_on, ends_on);

CREATE INDEX IF NOT EXISTS ix_activity_relation_user_related ON activity_relation(user_id, related_activity_id);
