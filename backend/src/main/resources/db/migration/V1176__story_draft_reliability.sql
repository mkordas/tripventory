-- TV-1170: Optimistic concurrency for story drafts, content-verified chunk idempotency,
-- and orphan PENDING chunk recovery timestamps.
ALTER TABLE story_draft
    ADD COLUMN IF NOT EXISTS row_version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE story_draft_chunk
    ADD COLUMN IF NOT EXISTS content_sha256 TEXT,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now();
