-- Bulk country history proposals (TV-700) are Tier C staging rows with their own source.
ALTER TABLE import_staging_proposal DROP CONSTRAINT IF EXISTS import_staging_proposal_source_check;
ALTER TABLE import_staging_proposal
    ADD CONSTRAINT import_staging_proposal_source_check CHECK (source IN ('BOOKING', 'TRAVEL_NOTE', 'COUNTRY_HISTORY'));
