-- Public movement facts only. Key includes the licensed account and request shape.
CREATE TABLE pulse_radar_cache (
    cache_key TEXT PRIMARY KEY,
    lease UUID,
    expires_at TIMESTAMPTZ NOT NULL,
    fetched_at TIMESTAMPTZ,
    movements JSONB
);
CREATE INDEX pulse_radar_expiry ON pulse_radar_cache(expires_at);
