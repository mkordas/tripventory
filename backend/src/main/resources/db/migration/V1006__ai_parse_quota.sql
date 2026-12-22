-- TV-1006: durable per-user and global daily AI parse counters (UTC calendar days).
CREATE TABLE ai_parse_user_daily (
    user_id UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    usage_day DATE NOT NULL,
    call_count INTEGER NOT NULL CHECK (call_count >= 0),
    PRIMARY KEY (user_id, usage_day)
);

CREATE TABLE ai_parse_global_daily (
    usage_day DATE PRIMARY KEY,
    call_count INTEGER NOT NULL CHECK (call_count >= 0)
);