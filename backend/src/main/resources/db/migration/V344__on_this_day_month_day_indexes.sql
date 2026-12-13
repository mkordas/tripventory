-- TV-344: "On This Day" reads one user's exact-day rows by calendar month/day without scanning other years' dates pairwise.
CREATE INDEX IF NOT EXISTS ix_visit_user_month_day ON visit_episode(user_id, (EXTRACT(MONTH FROM starts_on)), (EXTRACT(DAY FROM starts_on)))
    WHERE date_precision = 'EXACT_DAY' AND starts_on IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_road_trip_user_month_day ON road_trip_entry(user_id, (EXTRACT(MONTH FROM starts_on)), (EXTRACT(DAY FROM starts_on)))
    WHERE starts_on IS NOT NULL;
