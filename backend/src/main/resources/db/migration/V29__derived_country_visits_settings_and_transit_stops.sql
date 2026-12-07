-- Countries are derived from flights (a stay longer than the user's transit limit) and from road-trip city stops that are not
-- marked as transit. Marking a country by hand is an opt-in mode, off by default.
ALTER TABLE user_country_counting_options
    ADD COLUMN transit_threshold_minutes INTEGER NOT NULL DEFAULT 360,
    ADD COLUMN allow_manual_country_marking BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_transit_threshold_minutes CHECK (transit_threshold_minutes BETWEEN 30 AND 1440);

-- A stop flagged as transit (just passing through) does not count its country.
ALTER TABLE road_trip_city_stop ADD COLUMN is_transit BOOLEAN NOT NULL DEFAULT FALSE;
