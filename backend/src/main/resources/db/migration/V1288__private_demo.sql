-- A demo is a new account kind, not an alias for an existing private user.
ALTER TABLE app_user ADD COLUMN account_kind text NOT NULL DEFAULT 'STANDARD'
    CHECK (account_kind IN ('STANDARD','DEMO'));

CREATE FUNCTION keep_account_kind_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.account_kind IS DISTINCT FROM OLD.account_kind THEN
        RAISE EXCEPTION 'Account kind is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER app_user_kind_immutable BEFORE UPDATE OF account_kind ON app_user
    FOR EACH ROW EXECUTE FUNCTION keep_account_kind_immutable();

CREATE FUNCTION require_standard_oidc_account() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM app_user WHERE id = NEW.user_id AND account_kind = 'STANDARD') THEN
        RAISE EXCEPTION 'OIDC requires a standard account' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER oidc_identity_standard_kind BEFORE INSERT OR UPDATE OF user_id ON oidc_identity
    FOR EACH ROW EXECUTE FUNCTION require_standard_oidc_account();

CREATE TABLE private_demo_account (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    user_id uuid NOT NULL UNIQUE REFERENCES app_user(id) ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT false
);

CREATE FUNCTION require_demo_account_kind() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM app_user WHERE id = NEW.user_id AND account_kind = 'DEMO') THEN
        RAISE EXCEPTION 'A private demo requires a newly created demo account' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER private_demo_account_kind BEFORE INSERT OR UPDATE OF user_id ON private_demo_account
    FOR EACH ROW EXECUTE FUNCTION require_demo_account_kind();

CREATE TABLE private_demo_session (
    digest bytea PRIMARY KEY CHECK (octet_length(digest) = 32),
    user_id uuid NOT NULL REFERENCES private_demo_account(user_id) ON DELETE CASCADE,
    browser_binding uuid NOT NULL UNIQUE,
    generation bytea NOT NULL CHECK (octet_length(generation) = 32),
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
