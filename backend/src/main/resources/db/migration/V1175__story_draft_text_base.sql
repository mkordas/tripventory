-- TV-1170: keep the encrypted user-authored text as the base for subsequent recordings.
-- Earlier completed chunks still count toward duration and are idempotently replayable.
ALTER TABLE story_draft
    ADD COLUMN encrypted_text_base BYTEA,
    ADD COLUMN text_base_next_chunk_index INTEGER NOT NULL DEFAULT 0
        CHECK (text_base_next_chunk_index >= 0);

-- Preserve the existing authoritative transcript for fully synced drafts.
-- An in-progress draft with unfinished chunks keeps reconstructing its ordered segments.
UPDATE story_draft d
   SET encrypted_text_base = d.encrypted_transcript,
       text_base_next_chunk_index = d.next_chunk_index
 WHERE d.next_chunk_index = (
           SELECT COUNT(*) FROM story_draft_chunk c
            WHERE c.draft_id = d.id AND c.status = 'COMPLETED'
       )
   AND NOT EXISTS (
           SELECT 1 FROM story_draft_chunk c
            WHERE c.draft_id = d.id AND c.status <> 'COMPLETED'
       );
