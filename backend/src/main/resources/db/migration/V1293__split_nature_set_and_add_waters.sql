-- Additive schema only. The reviewed public catalogue cutover runs as one
-- explicitly admitted application transaction; never delete catalogue or user
-- history during Flyway startup before that transaction has verified its guards.
ALTER TABLE place_detail DROP CONSTRAINT ck_place_detail_category;
ALTER TABLE place_detail ADD CONSTRAINT ck_place_detail_category CHECK (category_code IN (
    'LANDMARK', 'PARK', 'ISLAND', 'PEAK', 'VOLCANO', 'WATERFALL', 'CAVE', 'GLACIER', 'DESERT', 'CANYON', 'CAPE',
    'RIVER', 'LAKE'));

CREATE TABLE catalogue_identity_cutover (
    edition TEXT PRIMARY KEY CHECK (edition = 'unesco-primary-v1'),
    activated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
