-- The combined waterfalls, caves and deserts set becomes three sets, and rivers and lakes join as new sets. All of them
-- are synced from catalogue/sets/*.tsv at startup. Canonical ATTRACTION entities and every user visit stay untouched:
-- the same 45 places are re-listed under the new set codes; only the retired set and its catalogue rows go away.
ALTER TABLE place_detail DROP CONSTRAINT ck_place_detail_category;
ALTER TABLE place_detail ADD CONSTRAINT ck_place_detail_category CHECK (category_code IN (
    'LANDMARK', 'PARK', 'ISLAND', 'PEAK', 'VOLCANO', 'WATERFALL', 'CAVE', 'GLACIER', 'DESERT', 'CANYON', 'CAPE',
    'RIVER', 'LAKE'));

DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE system_code = 'WORLD_WATERFALLS_CAVES_DESERTS');
DELETE FROM collection WHERE system_code = 'WORLD_WATERFALLS_CAVES_DESERTS';
DELETE FROM sight_collection WHERE collection_code = 'WORLD_WATERFALLS_CAVES_DESERTS';
