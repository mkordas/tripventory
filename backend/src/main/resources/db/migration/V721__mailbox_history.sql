-- TV-721. Still inert: no worker, provider or production key is configured.
-- Set only while a separately approved historical search is the sole reason to keep a receipt.
ALTER TABLE mailbox_receipt ADD COLUMN history_id UUID;
-- Review order without storing when the provider received a message.
ALTER TABLE mailbox_receipt ADD COLUMN sequence BIGINT GENERATED ALWAYS AS IDENTITY;
CREATE INDEX mailbox_history ON mailbox_receipt(connection_id, history_id) WHERE history_id IS NOT NULL;
