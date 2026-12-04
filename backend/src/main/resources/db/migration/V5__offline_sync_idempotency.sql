CREATE TABLE sync_mutation (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    client_mutation_id UUID NOT NULL,
    mutation_type VARCHAR(40) NOT NULL,
    activity_id UUID,
    response_body JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_sync_mutation_user_client UNIQUE (user_id, client_mutation_id),
    CONSTRAINT ck_sync_mutation_type CHECK (mutation_type IN ('FLIGHT_MANUAL_CORRECTION','VISIT_CREATE')),
    CONSTRAINT fk_sync_mutation_activity FOREIGN KEY (activity_id, user_id) REFERENCES activity(id, user_id)
);
CREATE INDEX ix_sync_mutation_user_created ON sync_mutation(user_id, created_at DESC);
