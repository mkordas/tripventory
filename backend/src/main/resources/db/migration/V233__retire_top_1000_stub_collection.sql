-- TV-233: the 15-item TOP_1000_SIGHTS stub is replaced by the curated World Sets (WORLD_ICONS_250 and four nature sets),
-- which are synced from catalogue/sets/*.tsv at startup. The canonical ATTRACTION entities and every user visit stay
-- untouched (the 15 stub places keep their ids); only the retired system set and its catalogue rows go away.
DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE system_code = 'TOP_1000_SIGHTS');
DELETE FROM collection WHERE system_code = 'TOP_1000_SIGHTS';
DELETE FROM sight_collection WHERE collection_code = 'TOP_1000_SIGHTS';
