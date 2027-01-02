-- Only operator-approved static campaign labels. Never store raw tracking identifiers.
ALTER TABLE mobile_commission_event ADD COLUMN campaign text
    CHECK (campaign ~ '^[A-Z][A-Z0-9_]{0,47}$');
