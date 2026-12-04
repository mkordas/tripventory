-- A captured journey can be made by car, motorcycle, camper, train, bus, ferry,
-- bicycle, on foot, hiking or another user-selected mode.
ALTER TABLE activity DROP CONSTRAINT ck_activity_type;
ALTER TABLE activity ADD CONSTRAINT ck_activity_type CHECK (activity_type IN (
    'FLIGHT', 'CAR_TRIP', 'MOTORCYCLE', 'CAMPER', 'TRAIN_RIDE', 'BUS_RIDE', 'FERRY_RIDE',
    'CYCLING', 'WALKING', 'OTHER_TRANSPORT', 'VISIT', 'STOP', 'TREKKING'
));

ALTER TABLE road_trip_entry ADD COLUMN travel_mode VARCHAR(20) NOT NULL DEFAULT 'CAR';
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_travel_mode CHECK (travel_mode IN (
    'CAR', 'MOTORCYCLE', 'CAMPER', 'TRAIN', 'BUS', 'FERRY', 'BICYCLE', 'WALKING', 'HIKING', 'OTHER'
));
CREATE INDEX ix_road_trip_entry_user_mode_created
    ON road_trip_entry(user_id, travel_mode, created_at DESC);
