-- Explicit catalogue succession preserves the original claim and criterion.
-- Only when the same user has also confirmed the successor does its credit supersede the old one.
CREATE TABLE attraction_achievement_successor (
    previous_parent_id UUID NOT NULL,
    previous_slug TEXT NOT NULL,
    successor_parent_id UUID NOT NULL,
    successor_slug TEXT NOT NULL,
    PRIMARY KEY (previous_parent_id, previous_slug),
    UNIQUE (successor_parent_id, successor_slug),
    FOREIGN KEY (previous_parent_id, previous_slug) REFERENCES attraction_achievement,
    FOREIGN KEY (successor_parent_id, successor_slug) REFERENCES attraction_achievement,
    CHECK ((previous_parent_id, previous_slug) <> (successor_parent_id, successor_slug))
);

CREATE VIEW effective_attraction_achievement_confirmation AS
SELECT c.*
  FROM attraction_achievement_confirmation c
 WHERE c.revoked_at IS NULL
   AND NOT EXISTS (
       SELECT 1
         FROM attraction_achievement_successor s
         JOIN attraction_achievement_confirmation successor
           ON successor.parent_geo_entity_id = s.successor_parent_id
          AND successor.slug = s.successor_slug
          AND successor.user_id = c.user_id
          AND successor.revoked_at IS NULL
        WHERE s.previous_parent_id = c.parent_geo_entity_id
          AND s.previous_slug = c.slug
   );
