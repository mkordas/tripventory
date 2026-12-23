CREATE TABLE aerodatabox_journey_budget (
    scope VARCHAR(32) PRIMARY KEY,
    attempts TIMESTAMPTZ[] NOT NULL
);
