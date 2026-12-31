CREATE TABLE deal_receipt (
    nonce uuid PRIMARY KEY,
    received_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX deal_receipt_time ON deal_receipt(received_at);

CREATE TABLE deal_lead (
    id uuid PRIMARY KEY,
    source text NOT NULL,
    external_id text NOT NULL,
    observed_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    rule_version integer NOT NULL,
    origin text NOT NULL CHECK (origin IN ('KRK','KTW')),
    destination text NOT NULL CHECK (destination ~ '^[A-Z]{3}$' AND destination <> origin),
    departure date NOT NULL,
    return_date date CHECK (return_date >= departure),
    region text NOT NULL,
    link_host text NOT NULL,
    test boolean NOT NULL,
    UNIQUE (source, external_id),
    CHECK (expires_at > observed_at)
);
CREATE INDEX deal_lead_recent ON deal_lead(test, received_at DESC);

CREATE TABLE deal_price (
    lead_id uuid REFERENCES deal_lead ON DELETE CASCADE,
    observed_at timestamptz NOT NULL,
    amount_minor bigint NOT NULL CHECK (amount_minor > 0),
    currency char(3) NOT NULL,
    fare text NOT NULL CHECK (fare IN ('REGULAR','WDC')),
    PRIMARY KEY (lead_id, observed_at, fare)
);

CREATE TABLE deal_variant (
    id uuid PRIMARY KEY,
    lead_id uuid NOT NULL REFERENCES deal_lead ON DELETE CASCADE,
    itinerary jsonb NOT NULL,
    verified_at timestamptz,
    link_checked_until timestamptz,
    rights_until timestamptz,
    publish_until timestamptz,
    withdrawn boolean NOT NULL DEFAULT false
);
CREATE INDEX deal_variant_live ON deal_variant(publish_until) WHERE NOT withdrawn;
CREATE INDEX deal_variant_lead ON deal_variant(lead_id);

CREATE TABLE deal_budget (
    period_start timestamptz PRIMARY KEY,
    reset_at timestamptz NOT NULL CHECK (reset_at > period_start),
    cap integer NOT NULL CHECK (cap BETWEEN 0 AND 1000),
    spent integer NOT NULL CHECK (spent >= 0),
    paused boolean NOT NULL DEFAULT true,
    hard_free_cap boolean NOT NULL DEFAULT false
);
CREATE TABLE deal_run (
    slot text PRIMARY KEY,
    period_start timestamptz NOT NULL REFERENCES deal_budget,
    reserved integer NOT NULL CHECK (reserved > 0),
    actual integer CHECK (actual >= 0),
    started_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX deal_run_period ON deal_run(period_start);
