-- TV-214 (OD-08): remember the lifecycle status an activity had before it was soft-deleted so Trash can restore it faithfully.
ALTER TABLE activity ADD COLUMN status_before_delete VARCHAR(30);
ALTER TABLE activity ADD CONSTRAINT ck_activity_status_before_delete
    CHECK (status_before_delete IS NULL OR status_before_delete IN ('PLANNED', 'CONFIRMED', 'COMPLETED', 'CANCELLED'));
-- Trash listing: a user's soft-deleted activities, newest deletion first.
CREATE INDEX ix_activity_user_trash ON activity(user_id, deleted_at DESC) WHERE status = 'SOFT_DELETED';
