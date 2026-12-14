-- TV-344: "On This Day" reads one user's exact-day rows by calendar month/day without scanning other years' dates pairwise.
CREATE INDEX IF NOT EXISTS ix_visit_user_month_day ON visit_episode(user_id, (EXTRACT(MONTH FROM starts_on)), (EXTRACT(DAY FROM starts_on)))
    WHERE date_precision = 'EXACT_DAY' AND starts_on IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_road_trip_user_month_day ON road_trip_entry(user_id, (EXTRACT(MONTH FROM starts_on)), (EXTRACT(DAY FROM starts_on)))
    WHERE starts_on IS NOT NULL;

-- Same expression as the flight anniversary query; timestamps are local, without time zone.
CREATE INDEX IF NOT EXISTS ix_flight_user_month_day ON flight_activity(user_id,
    (EXTRACT(MONTH FROM (CASE WHEN time_precision = 'DATE_ONLY' THEN scheduled_departure_date ELSE COALESCE(actual_departure_local, scheduled_departure_local)::date END))),
    (EXTRACT(DAY FROM (CASE WHEN time_precision = 'DATE_ONLY' THEN scheduled_departure_date ELSE COALESCE(actual_departure_local, scheduled_departure_local)::date END))));
