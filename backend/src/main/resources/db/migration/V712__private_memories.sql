-- Client-generated IDs are scoped to one owner. Retain the key after explicit
-- deletion so a delayed create cannot bring a deleted entry back.
CREATE TABLE private_memory (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    id UUID NOT NULL,
    version BIGINT NOT NULL CHECK (version > 0),
    content TEXT,
    unlock_on DATE,
    unlock_zone TEXT,
    unlock_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    PRIMARY KEY (user_id, id),
    CHECK ((unlock_on IS NULL) = (unlock_zone IS NULL)),
    CHECK ((unlock_on IS NULL) = (unlock_at IS NULL)),
    CHECK ((deleted_at IS NULL) = (content IS NOT NULL)),
    CHECK (deleted_at IS NULL OR unlock_at IS NULL)
);
