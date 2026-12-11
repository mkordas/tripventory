-- Exact map point of an attraction achievement (a sub-attraction such as a viewpoint, hut or lake); NULL when it has no single point.
ALTER TABLE attraction_achievement
    ADD COLUMN latitude DOUBLE PRECISION CHECK (latitude BETWEEN -90 AND 90),
    ADD COLUMN longitude DOUBLE PRECISION CHECK (longitude BETWEEN -180 AND 180),
    ADD CONSTRAINT ck_attraction_achievement_point CHECK ((latitude IS NULL) = (longitude IS NULL));
