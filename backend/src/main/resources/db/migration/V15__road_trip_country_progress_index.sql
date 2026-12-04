-- The visited-country read model unions historical city stops per user.
CREATE INDEX ix_road_trip_city_stop_user_trip
    ON road_trip_city_stop(user_id, road_trip_id);
