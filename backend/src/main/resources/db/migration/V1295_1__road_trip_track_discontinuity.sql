-- Additive, backwards-compatible: old points are uninterrupted unless proven otherwise.
ALTER TABLE road_trip_track_point ADD COLUMN discontinuity_before boolean NOT NULL DEFAULT false;
