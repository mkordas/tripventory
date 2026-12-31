-- Add optional client operation idempotency key and payload digest for compare invitations (Round 5 A2a).
ALTER TABLE public_compare_invitation
    ADD COLUMN client_operation_id VARCHAR(64) NULL UNIQUE,
    ADD COLUMN payload_digest VARCHAR(64) NULL;
