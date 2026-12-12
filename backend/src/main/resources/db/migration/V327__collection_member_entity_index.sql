-- TV-327: reverse lookup for set reads. Given a user's touched entities, find the SYSTEM_SET collections
-- that have an active membership for them without scanning every collection_member row.
CREATE INDEX IF NOT EXISTS ix_collection_member_entity_active
    ON collection_member(geo_entity_id, collection_id) WHERE removed_at IS NULL;
