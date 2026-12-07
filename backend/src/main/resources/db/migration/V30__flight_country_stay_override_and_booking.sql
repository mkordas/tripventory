-- TV-101: the user can always override how one landing is treated for country counting (a short connection can be
-- forced to count, a long stay can be forced to transit) and can keep a booking code with a flight.
CREATE TABLE flight_country_stay_override (
    activity_id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    mode VARCHAR(12) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_flight_country_stay_mode CHECK (mode IN ('COUNT', 'TRANSIT')),
    CONSTRAINT fk_flight_country_stay_activity FOREIGN KEY (activity_id) REFERENCES activity(id) ON DELETE CASCADE
);
CREATE INDEX ix_flight_country_stay_user ON flight_country_stay_override(user_id);

CREATE TABLE flight_booking_detail (
    activity_id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    booking_code VARCHAR(16) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_flight_booking_code CHECK (booking_code ~ '^[A-Z0-9]{5,8}$'),
    CONSTRAINT fk_flight_booking_activity FOREIGN KEY (activity_id) REFERENCES activity(id) ON DELETE CASCADE
);
