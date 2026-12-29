ALTER TABLE activity DROP CONSTRAINT ck_activity_type;
ALTER TABLE activity ADD CONSTRAINT ck_activity_type CHECK (activity_type IN (
    'FLIGHT', 'CAR_TRIP', 'MOTORCYCLE', 'CAMPER', 'TRAIN_RIDE', 'BUS_RIDE', 'FERRY_RIDE', 'HELICOPTER_RIDE',
    'CYCLING', 'WALKING', 'OTHER_TRANSPORT', 'UNKNOWN_TRANSPORT', 'VISIT', 'STOP', 'TREKKING'));

ALTER TABLE road_trip_entry DROP CONSTRAINT ck_road_trip_travel_mode;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_travel_mode CHECK (travel_mode IN (
    'CAR', 'MOTORCYCLE', 'CAMPER', 'TRAIN', 'BUS', 'FERRY', 'HELICOPTER', 'BICYCLE', 'WALKING', 'HIKING', 'OTHER', 'UNKNOWN'));

ALTER TABLE travel_journey_leg DROP CONSTRAINT ck_journey_leg_mode;
ALTER TABLE travel_journey_leg ADD CONSTRAINT ck_journey_leg_mode CHECK (travel_mode IN (
        'CAR', 'MOTORCYCLE', 'CAMPER', 'TRAIN', 'BUS', 'FERRY', 'HELICOPTER', 'BICYCLE', 'WALKING', 'HIKING', 'OTHER', 'UNKNOWN'));
