-- Country Profile account-scoped state and shared public FX reference rate cache (V930).
-- Strictly additive; no existing tables or columns modified.

CREATE TABLE IF NOT EXISTS user_traveller_settings (
    user_id UUID PRIMARY KEY,
    settings_json TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS user_country_checklist_state (
    user_id UUID NOT NULL,
    country_key TEXT NOT NULL,
    trip_key TEXT NOT NULL DEFAULT '',
    item_key TEXT NOT NULL,
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    rule_version TEXT NOT NULL DEFAULT 'v1',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, country_key, trip_key, item_key)
);

CREATE INDEX IF NOT EXISTS idx_user_country_checklist_user_country
    ON user_country_checklist_state (user_id, country_key);

CREATE TABLE IF NOT EXISTS user_saved_countries (
    user_id UUID NOT NULL,
    country_key TEXT NOT NULL,
    saved_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, country_key)
);

CREATE TABLE IF NOT EXISTS user_saved_itineraries (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    country_key TEXT NOT NULL,
    title TEXT NOT NULL,
    days INT NOT NULL,
    style TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_user_saved_itineraries_user_country
    ON user_saved_itineraries (user_id, country_key);

-- Shared public reference rates cache (never stores any user ID, amount, or itinerary data).
CREATE TABLE IF NOT EXISTS fx_reference_rates_cache (
    base_currency TEXT NOT NULL,
    quote_currency TEXT NOT NULL,
    rate DOUBLE PRECISION NOT NULL,
    publication_date TEXT NOT NULL,
    provider TEXT NOT NULL,
    retrieved_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (base_currency, quote_currency)
);
