ALTER TABLE flight_personal_track DROP CONSTRAINT flight_personal_track_source_check;
ALTER TABLE flight_personal_track ADD CONSTRAINT flight_personal_track_source_check
    CHECK (source = 'WINGBITS') NOT VALID;

CREATE TABLE flight_wingbits_binding (
    flight_id uuid PRIMARY KEY REFERENCES flight_activity(activity_id) ON DELETE CASCADE,
    owner_id uuid NOT NULL,
    leg text NOT NULL,
    aircraft_hex text NOT NULL CHECK (aircraft_hex ~ '^[0-9a-f]{6}$'),
    FOREIGN KEY (flight_id, owner_id) REFERENCES activity(id, user_id) ON DELETE CASCADE
);

CREATE TABLE flight_wingbits_request (
    flight_id uuid PRIMARY KEY REFERENCES flight_activity(activity_id) ON DELETE CASCADE,
    owner_id uuid NOT NULL,
    leg text NOT NULL,
    due_at timestamptz NOT NULL,
    FOREIGN KEY (flight_id, owner_id) REFERENCES activity(id, user_id) ON DELETE CASCADE
);
CREATE INDEX flight_wingbits_due ON flight_wingbits_request(due_at);
