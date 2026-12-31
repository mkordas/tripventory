-- Revocable, short-lived anonymous Compare Our Worlds invitations (A4).
-- Stores SHA-256 hashes of opaque share and owner-management tokens only; never raw tokens.
CREATE TABLE public_compare_invitation (
    id UUID PRIMARY KEY,
    share_token_hash VARCHAR(64) NOT NULL UNIQUE,
    manage_token_hash VARCHAR(64) NOT NULL,
    definition VARCHAR(32) NOT NULL,
    country_keys TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ NULL
);

CREATE INDEX idx_public_compare_invitation_expires_at
    ON public_compare_invitation (expires_at);
