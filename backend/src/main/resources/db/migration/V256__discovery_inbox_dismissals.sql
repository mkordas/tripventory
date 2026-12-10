-- TV-256: Discovery Inbox prompts (Epistemic Tier C) are derived at read time from flights and the sight catalogue.
-- Only the user's dismissal is stored; it never touches a flight, stay or visit record. The key is the prompt's
-- stable identity (kind plus the flights / sight it is about), so a prompt stays dismissed until its data changes.
CREATE TABLE discovery_prompt_dismissal (
    user_id      UUID NOT NULL REFERENCES app_user(id),
    prompt_key   VARCHAR(160) NOT NULL,
    dismissed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, prompt_key)
);
