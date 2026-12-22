-- TV-1170 (OD-61): Temporary encrypted story drafts (max 7-day TTL) and dedicated audio-second quotas.
-- Audio bytes are NULLed immediately after transcription succeeds.

CREATE TABLE story_draft (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL DEFAULT 'RECORDING' CHECK (status IN ('RECORDING','EDITING','PARSED')),
    encrypted_transcript BYTEA,
    total_duration_seconds INTEGER NOT NULL DEFAULT 0 CHECK (total_duration_seconds >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_story_draft_ttl CHECK (expires_at <= created_at + INTERVAL '7 days' + INTERVAL '1 minute')
);
CREATE INDEX ix_story_draft_user_updated ON story_draft(user_id, updated_at DESC);
CREATE INDEX ix_story_draft_expires ON story_draft(expires_at);

CREATE TABLE story_draft_chunk (
    id UUID PRIMARY KEY,
    draft_id UUID NOT NULL REFERENCES story_draft(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    chunk_index INTEGER NOT NULL CHECK (chunk_index >= 0),
    idempotency_key VARCHAR(128) NOT NULL,
    mime_type VARCHAR(64) NOT NULL,
    duration_seconds INTEGER NOT NULL CHECK (duration_seconds >= 0),
    overlap_ms INTEGER NOT NULL DEFAULT 0 CHECK (overlap_ms >= 0),
    encrypted_audio BYTEA, -- NULLed immediately once segment transcript is stored!
    encrypted_segment_transcript BYTEA,
    audio_deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_story_draft_chunk_index UNIQUE (draft_id, chunk_index),
    CONSTRAINT uq_story_draft_chunk_idem UNIQUE (draft_id, idempotency_key)
);
CREATE INDEX ix_story_draft_chunk_draft ON story_draft_chunk(draft_id, chunk_index);

-- Dedicated audio-second quotas so internal recording chunks never exhaust daily AI parse quota.
CREATE TABLE story_audio_quota_user_daily (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    usage_day DATE NOT NULL,
    used_seconds INTEGER NOT NULL DEFAULT 0 CHECK (used_seconds >= 0),
    PRIMARY KEY (user_id, usage_day)
);

CREATE TABLE story_audio_quota_global_daily (
    usage_day DATE PRIMARY KEY,
    used_seconds INTEGER NOT NULL DEFAULT 0 CHECK (used_seconds >= 0)
);
