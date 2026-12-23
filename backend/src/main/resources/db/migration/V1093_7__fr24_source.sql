ALTER TABLE flight_personal_track DROP CONSTRAINT flight_personal_track_source_check;
ALTER TABLE flight_personal_track ADD CONSTRAINT flight_personal_track_source_check
    CHECK (source = 'FR24') NOT VALID;
