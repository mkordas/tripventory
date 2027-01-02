CREATE TABLE mobile_commission_event (
    partner text NOT NULL CHECK (partner IN ('AIRALO','MOBIMATTER')),
    transaction_key text NOT NULL,
    item_key text NOT NULL,
    revision bigint NOT NULL CHECK (revision >= 0),
    stage text NOT NULL CHECK (stage IN ('PENDING','APPROVED','REJECTED','PAID','REVERSED')),
    minor bigint NOT NULL CHECK (minor BETWEEN 0 AND 1000000000000),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    imported_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (partner, transaction_key, item_key, revision)
);

-- One durable reservation per attempted page, shared by every replica.
CREATE TABLE mobile_catalogue_budget (
    partner text NOT NULL CHECK (partner IN ('AIRALO','MOBIMATTER')),
    utc_day date NOT NULL,
    calls integer NOT NULL CHECK (calls > 0),
    PRIMARY KEY (partner, utc_day)
);

CREATE TABLE mobile_catalogue_sync (
    partner text PRIMARY KEY CHECK (partner IN ('AIRALO','MOBIMATTER')),
    next_run timestamptz NOT NULL,
    last_success timestamptz,
    failures integer NOT NULL DEFAULT 0,
    state text NOT NULL
);

-- No links, prices or publication rights can originate here.
CREATE TABLE mobile_catalogue_stage (
    partner text NOT NULL REFERENCES mobile_catalogue_sync(partner),
    sku text NOT NULL,
    hints text NOT NULL,
    PRIMARY KEY (partner, sku)
);
