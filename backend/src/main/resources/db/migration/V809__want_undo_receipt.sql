-- A reversible SET/CLEAR receipt references only the affected episode IDs, not copied personal dates or evidence.
ALTER TABLE place_want_operation
    ADD COLUMN undo_place_id UUID,
    ADD COLUMN previous_episode_id UUID,
    ADD COLUMN created_episode_id UUID;
