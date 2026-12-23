-- Admission has a 24-hour global limit even when an owner deletes a flight.
-- Minimize retained metadata: no account/flight-row identity, only a one-way leg key.
ALTER TABLE flight_archive_attempt ADD COLUMN leg_key text;
UPDATE flight_archive_attempt SET leg_key = encode(sha256(convert_to(leg, 'UTF8')), 'hex');
ALTER TABLE flight_archive_attempt ALTER COLUMN leg_key SET NOT NULL;
ALTER TABLE flight_archive_attempt ADD CONSTRAINT ck_archive_attempt_leg_key CHECK (leg_key ~ '^[0-9a-f]{64}$');
ALTER TABLE flight_archive_attempt DROP COLUMN flight_id, DROP COLUMN leg;
CREATE INDEX flight_archive_attempt_leg_key ON flight_archive_attempt(leg_key, started_at);
