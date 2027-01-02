ALTER TABLE deal_hint ADD COLUMN trip text NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN semantics text NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN fetched_at timestamptz,
    ADD COLUMN rule_version integer,
    ADD COLUMN reason text NOT NULL DEFAULT 'NEEDS_ENRICHMENT',
    ADD COLUMN lead_id uuid REFERENCES deal_lead ON DELETE SET NULL;
CREATE INDEX deal_hint_lead ON deal_hint(lead_id);

CREATE TABLE deal_job (
    lead_id uuid NOT NULL REFERENCES deal_lead ON DELETE CASCADE,
    fare text NOT NULL CHECK (fare IN ('REGULAR','WDC')),
    phase text NOT NULL CHECK (phase IN ('CALENDAR','BOOKING')),
    due timestamptz NOT NULL DEFAULT now(),
    lease uuid,
    attempts integer NOT NULL DEFAULT 0,
    reason text NOT NULL DEFAULT 'QUEUED',
    PRIMARY KEY (lead_id, fare, phase)
);
CREATE INDEX deal_job_due ON deal_job(phase,due,lead_id);
CREATE INDEX deal_variant_cursor ON deal_variant ((itinerary->>'id'), (id::text));
CREATE TABLE deal_slot (
    hour_utc bigint PRIMARY KEY, lease uuid NOT NULL,
    retry_at timestamptz NOT NULL, outcome text NOT NULL DEFAULT 'RUNNING',
    updated_at timestamptz NOT NULL DEFAULT now()
);
-- Calendar results are intentionally not proof of inventory.
INSERT INTO deal_job(lead_id,fare,phase)
SELECT DISTINCT l.id,f.fare,t.phase FROM deal_lead l JOIN deal_price p ON p.lead_id=l.id
CROSS JOIN (VALUES ('REGULAR'),('WDC')) f(fare)
CROSS JOIN (VALUES ('BOOKING'),('CALENDAR')) t(phase)
WHERE (f.fare=p.fare OR l.carrier='W6')
 AND (t.phase='BOOKING' OR (l.return_date IS NULL AND l.carrier IN ('FR','W6') AND l.stops=0 AND l.charter=false))
 AND l.state IN ('REVIEW','VERIFY','PUBLISHED') AND l.expires_at>now() ON CONFLICT DO NOTHING;
ALTER TABLE deal_hint ADD COLUMN test boolean NOT NULL DEFAULT false;
