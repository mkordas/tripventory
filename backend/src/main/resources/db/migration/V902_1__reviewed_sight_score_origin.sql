-- Existing preview rows have unknown provenance. Startup adopts only exact, unchanged seed rows.
ALTER TABLE sight_score ADD COLUMN repository_managed BOOLEAN;
-- New direct/operator writes must opt in explicitly to repository management.
ALTER TABLE sight_score ALTER COLUMN repository_managed SET DEFAULT FALSE;
