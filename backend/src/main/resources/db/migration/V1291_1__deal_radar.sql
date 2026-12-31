ALTER TABLE deal_lead ADD COLUMN state text NOT NULL DEFAULT 'REVIEW'
    CHECK (state IN ('REVIEW','VERIFY','REJECTED','EXPIRED','PAUSED','PUBLISHED','WITHDRAWN'));
ALTER TABLE deal_lead ADD COLUMN revision integer NOT NULL DEFAULT 0;
CREATE TABLE deal_policy (
    version integer PRIMARY KEY CHECK (version > 0),
    settings jsonb NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE deal_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    action text NOT NULL,
    lead_id uuid REFERENCES deal_lead ON DELETE SET NULL,
    revision integer NOT NULL,
    happened_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX deal_audit_lead ON deal_audit(lead_id, happened_at DESC);
CREATE INDEX deal_lead_destination ON deal_lead(destination, departure);
CREATE TABLE deal_delivery (
    user_id uuid NOT NULL REFERENCES user_traveller_settings(user_id) ON DELETE CASCADE,
    variant_id uuid NOT NULL REFERENCES deal_variant(id) ON DELETE CASCADE,
    channel text NOT NULL CHECK (channel IN ('TEST','DIGEST','ALERT')),
    delivered_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, variant_id)
);
CREATE INDEX deal_delivery_user ON deal_delivery(user_id, delivered_at DESC);
CREATE INDEX deal_delivery_variant ON deal_delivery(variant_id);
ALTER TABLE deal_lead ADD COLUMN country_iso2 char(2),
    ADD COLUMN carrier text, ADD COLUMN charter boolean, ADD COLUMN stops integer CHECK (stops BETWEEN 0 AND 12),
    ADD COLUMN self_transfer boolean, ADD COLUMN bag_kg integer CHECK (bag_kg BETWEEN 0 AND 100),
    ADD COLUMN published_at timestamptz;
ALTER TABLE deal_receipt ADD COLUMN outcome text;

-- No grants or account balance are seeded. Rights must cover the upstream and intermediary independently.
CREATE TABLE deal_grant (
    source text PRIMARY KEY,
    evidence text NOT NULL CHECK (evidence LIKE 'https://%'),
    checked_at timestamptz NOT NULL,
    until_at timestamptz NOT NULL CHECK (until_at > checked_at),
    retrieval boolean NOT NULL DEFAULT false,
    history boolean NOT NULL DEFAULT false,
    commercial boolean NOT NULL DEFAULT false,
    prices boolean NOT NULL DEFAULT false,
    links boolean NOT NULL DEFAULT false,
    media boolean NOT NULL DEFAULT false,
    ttl_seconds integer NOT NULL CHECK (ttl_seconds BETWEEN 1 AND 86400)
);
ALTER TABLE deal_budget ADD COLUMN remaining integer CHECK (remaining BETWEEN 0 AND 1000),
    ADD COLUMN confirmed_at timestamptz, ADD COLUMN retry_at timestamptz;
ALTER TABLE deal_run ADD COLUMN outcome text NOT NULL DEFAULT 'RESERVED',
    ADD COLUMN purpose text NOT NULL DEFAULT 'DISCOVERY';
CREATE TABLE deal_method (
    path text PRIMARY KEY,
    max_cost integer NOT NULL CHECK (max_cost BETWEEN 1 AND 1000),
    confirmed_until timestamptz NOT NULL
);
CREATE TABLE deal_hint (
    slot text REFERENCES deal_run(slot) ON DELETE CASCADE,
    position integer NOT NULL,
    origin char(3) NOT NULL CHECK (origin IN ('KRK','KTW')),
    target text NOT NULL,
    provider text NOT NULL,
    departure date, return_date date,
    currency char(3) NOT NULL, minor bigint NOT NULL CHECK (minor > 0),
    club boolean NOT NULL, expires_at timestamptz NOT NULL,
    PRIMARY KEY (slot,position)
);
CREATE INDEX deal_hint_expiry ON deal_hint(expires_at);
ALTER TABLE deal_variant ADD COLUMN provider text,
    ADD COLUMN fingerprint text, ADD COLUMN checked_link_host text;
CREATE INDEX deal_variant_fingerprint ON deal_variant(fingerprint,verified_at DESC);
CREATE TABLE deal_confirmation (
    lead_id uuid REFERENCES deal_lead(id) ON DELETE CASCADE,
    checked_at timestamptz NOT NULL,
    kind text NOT NULL CHECK (kind IN ('CALENDAR','ITINERARY')),
    currency char(3) NOT NULL,
    amount_minor bigint CHECK (amount_minor > 0),
    club boolean NOT NULL,
    PRIMARY KEY (lead_id,checked_at,kind,club)
);
