-- Independent of the bounded live cache. Only approved historical data may enter here.
CREATE TABLE flight_personal_track (
    flight_id uuid PRIMARY KEY REFERENCES flight_activity(activity_id) ON DELETE CASCADE,
    owner_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    leg text NOT NULL,
    source text NOT NULL CHECK (source = 'OPENSKY'),
    acquired_at timestamptz NOT NULL DEFAULT now(),
    observations jsonb NOT NULL CHECK (jsonb_array_length(observations) >= 2),
    FOREIGN KEY (flight_id, owner_id) REFERENCES activity(id, user_id) ON DELETE CASCADE
);

CREATE TABLE flight_archive_attempt (
    flight_id uuid NOT NULL REFERENCES flight_activity(activity_id) ON DELETE CASCADE,
    leg text NOT NULL,
    started_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX flight_archive_attempt_time ON flight_archive_attempt(started_at);
CREATE INDEX flight_archive_attempt_leg ON flight_archive_attempt(leg, started_at);
