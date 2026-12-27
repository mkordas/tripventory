CREATE TABLE private_demo_account (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    user_id uuid NOT NULL UNIQUE REFERENCES app_user(id) ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT false
);

CREATE TABLE private_demo_session (
    digest bytea PRIMARY KEY CHECK (octet_length(digest) = 32),
    user_id uuid NOT NULL REFERENCES private_demo_account(user_id) ON DELETE CASCADE,
    generation bytea NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE INDEX private_demo_session_expiry ON private_demo_session(expires_at);

-- Re-enabling the same account must never resurrect an old browser session.
CREATE FUNCTION revoke_disabled_private_demo() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM private_demo_session WHERE user_id = OLD.user_id;
    RETURN NEW;
END $$;
CREATE TRIGGER private_demo_disable AFTER UPDATE OF enabled ON private_demo_account
    FOR EACH ROW WHEN (OLD.enabled AND NOT NEW.enabled) EXECUTE FUNCTION revoke_disabled_private_demo();

-- TVX legs can carry a travel-date window independent of the overall journey.
ALTER TABLE travel_journey_leg ADD COLUMN leg_dates jsonb;
ALTER TABLE travel_journey_leg DROP CONSTRAINT ck_journey_leg_mode;
ALTER TABLE travel_journey_leg ADD CONSTRAINT ck_journey_leg_mode CHECK (travel_mode IN (
  'CAR','MOTORCYCLE','CAMPER','TRAIN','BUS','FERRY','BICYCLE','WALKING','HIKING','OTHER','UNKNOWN','HELICOPTER'
));
