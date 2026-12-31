-- Operational cache. No passenger, booking or aircraft identity in the occurrence key.
CREATE TABLE pulse_occurrence (
    occurrence_id UUID PRIMARY KEY,
    leg_key TEXT UNIQUE NOT NULL,
    departure_at TIMESTAMPTZ NOT NULL,
    arrival_at TIMESTAMPTZ NOT NULL,
    due_at TIMESTAMPTZ,
    suspended BOOLEAN NOT NULL DEFAULT FALSE,
    lease_id UUID,
    leased_until TIMESTAMPTZ,
    observed_at TIMESTAMPTZ,
    valid_until TIMESTAMPTZ,
    reading JSONB,
    revision BIGINT NOT NULL DEFAULT 0,
    failures INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX pulse_due ON pulse_occurrence(due_at) WHERE due_at IS NOT NULL;
CREATE INDEX pulse_expiry ON pulse_occurrence(arrival_at);

CREATE TABLE pulse_watch (
    flight_id UUID PRIMARY KEY REFERENCES flight_activity(activity_id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    segment_version BIGINT NOT NULL,
    occurrence_id UUID REFERENCES pulse_occurrence(occurrence_id) ON DELETE SET NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    preferences JSONB NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    FOREIGN KEY(flight_id, user_id) REFERENCES activity(id, user_id) ON DELETE CASCADE
);
CREATE INDEX pulse_owner ON pulse_watch(user_id, flight_id);
CREATE INDEX pulse_observers ON pulse_watch(occurrence_id, enabled);
CREATE TABLE pulse_device (
    device_id UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    platform TEXT NOT NULL CHECK(platform IN ('ANDROID','IOS','WEB','ACTIVITY')),
    token TEXT NOT NULL,
    activity_flight_id UUID REFERENCES pulse_watch(flight_id) ON DELETE CASCADE,
    CHECK ((platform = 'ACTIVITY') = (activity_flight_id IS NOT NULL)),
    locale TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    UNIQUE (user_id, device_id)
);
CREATE INDEX pulse_device_session ON pulse_device(session_id);
CREATE INDEX pulse_device_expiry ON pulse_device(expires_at);
CREATE TABLE pulse_change (
    change_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurrence_id UUID NOT NULL REFERENCES pulse_occurrence ON DELETE CASCADE,
    revision BIGINT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    field TEXT NOT NULL,
    previous_value TEXT,
    next_value TEXT,
    UNIQUE(occurrence_id, revision, field)
);
CREATE INDEX pulse_history ON pulse_change(occurrence_id, change_id DESC);
CREATE TABLE pulse_delivery (
    change_id BIGINT NOT NULL REFERENCES pulse_change ON DELETE CASCADE,
    device_id UUID NOT NULL,
    user_id UUID NOT NULL,
    flight_id UUID NOT NULL REFERENCES pulse_watch ON DELETE CASCADE,
    watch_version BIGINT NOT NULL,
    due_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    lease_id UUID,
    PRIMARY KEY (change_id, device_id),
    FOREIGN KEY(user_id,device_id) REFERENCES pulse_device(user_id,device_id) ON DELETE CASCADE
);
CREATE INDEX pulse_delivery_due ON pulse_delivery(due_at);
-- Never cascade quota records on consent withdrawal, expiry or account deletion.
CREATE TABLE pulse_attempt (
    scope TEXT NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    operation TEXT NOT NULL,
    occurrence_id UUID,
    units INT NOT NULL CHECK(units > 0)
);
CREATE INDEX pulse_attempt_window ON pulse_attempt(scope, attempted_at);
CREATE INDEX pulse_attempt_leg ON pulse_attempt(occurrence_id, attempted_at);
