CREATE TABLE mobile_commission_event (
    partner text NOT NULL,
    transaction_key text NOT NULL,
    item_key text NOT NULL,
    revision bigint NOT NULL CHECK (revision >= 0),
    stage text NOT NULL CHECK (stage IN ('PENDING','APPROVED','REJECTED','PAID','REVERSED')),
    minor bigint NOT NULL CHECK (minor BETWEEN 0 AND 1000000000000),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    imported_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (partner, transaction_key, item_key, revision)
);
