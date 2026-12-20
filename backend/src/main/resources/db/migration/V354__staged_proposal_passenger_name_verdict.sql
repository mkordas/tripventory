-- TV-354: store only MATCH / OTHER_NAME / NO_NAME on staged bookings; never persist traveller names.
ALTER TABLE import_staging_proposal
    ADD COLUMN passenger_name_verdict TEXT NULL
        CHECK (passenger_name_verdict IN ('MATCH', 'OTHER_NAME', 'NO_NAME'));