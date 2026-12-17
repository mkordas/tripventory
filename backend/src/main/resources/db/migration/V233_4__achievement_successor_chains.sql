-- Historic keys can occur in an edge without a definition in a fresh installation.
-- Preserve the existing edges; only the foreign-key target changes.
DO $$
DECLARE fk record;
BEGIN
    FOR fk IN SELECT conname FROM pg_constraint
               WHERE conrelid = 'attraction_achievement_successor'::regclass AND contype = 'f'
    LOOP
        EXECUTE format('ALTER TABLE attraction_achievement_successor DROP CONSTRAINT %I', fk.conname);
    END LOOP;
END $$;

ALTER TABLE attraction_achievement_successor
    ADD CONSTRAINT achievement_successor_previous_entity_fk FOREIGN KEY (previous_parent_id) REFERENCES geo_entity(id),
    ADD CONSTRAINT achievement_successor_next_entity_fk FOREIGN KEY (successor_parent_id) REFERENCES geo_entity(id),
    ADD CONSTRAINT achievement_successor_valid_slugs CHECK (
        previous_slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND successor_slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'
    );

CREATE INDEX IF NOT EXISTS ix_attraction_achievement_confirmation_definition
    ON attraction_achievement_confirmation(parent_geo_entity_id, slug);

CREATE VIEW attraction_achievement_successor_path AS
WITH RECURSIVE paths(previous_parent_id, previous_slug, successor_parent_id, successor_slug) AS (
    SELECT previous_parent_id, previous_slug, successor_parent_id, successor_slug
      FROM attraction_achievement_successor
    UNION
    SELECT p.previous_parent_id, p.previous_slug, edge.successor_parent_id, edge.successor_slug
      FROM paths p JOIN attraction_achievement_successor edge
        ON (p.successor_parent_id, p.successor_slug) = (edge.previous_parent_id, edge.previous_slug)
)
SELECT * FROM paths;

-- Credit the newest explicitly confirmed member, not the newest catalogue row.
CREATE OR REPLACE VIEW effective_attraction_achievement_confirmation AS
SELECT c.*
  FROM attraction_achievement_confirmation c
 WHERE c.revoked_at IS NULL
   AND NOT EXISTS (
       SELECT 1
         FROM attraction_achievement_successor_path p
         JOIN attraction_achievement_confirmation successor
           ON (successor.parent_geo_entity_id, successor.slug) = (p.successor_parent_id, p.successor_slug)
          AND successor.user_id = c.user_id AND successor.revoked_at IS NULL
        WHERE (p.previous_parent_id, p.previous_slug) = (c.parent_geo_entity_id, c.slug)
          AND (p.previous_parent_id, p.previous_slug) <> (p.successor_parent_id, p.successor_slug)
   );
