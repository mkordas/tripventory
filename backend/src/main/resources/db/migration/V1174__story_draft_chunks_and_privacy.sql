-- TV-1170 (Pass 2, OD-61, §7, §12):
-- 1. Remove permanent raw story excerpt storage from travel_journey (OD-61 permits temporary encrypted
--    drafts for at most 7 days, deleted on confirm/discard/sign-out/erasure — never permanent retention).
-- 2. Track explicit audio chunk status, error details, retry count, language hint, and persisted
--    next_chunk_index on story_draft so resumed sessions never reset sequence numbers, failed encrypted
--    audio is preserved for retry, and transcripts stitch deterministically by chunk_index ASC.

UPDATE travel_journey SET raw_story_excerpt = NULL WHERE raw_story_excerpt IS NOT NULL;
ALTER TABLE travel_journey DROP COLUMN IF EXISTS raw_story_excerpt;

ALTER TABLE story_draft
    ADD COLUMN IF NOT EXISTS next_chunk_index INTEGER NOT NULL DEFAULT 0 CHECK (next_chunk_index >= 0);

UPDATE story_draft d
   SET next_chunk_index = COALESCE(
       (SELECT MAX(c.chunk_index) + 1 FROM story_draft_chunk c WHERE c.draft_id = d.id),
       0
   );

ALTER TABLE story_draft_chunk
    ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED'
        CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(240),
    ADD COLUMN IF NOT EXISTS retry_count INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    ADD COLUMN IF NOT EXISTS language_hint VARCHAR(32);

CREATE INDEX IF NOT EXISTS ix_story_draft_chunk_status
    ON story_draft_chunk(draft_id, status, chunk_index);
