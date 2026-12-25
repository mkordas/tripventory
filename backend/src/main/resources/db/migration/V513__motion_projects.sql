-- TV-513: private Motion projects and their immutable revisions (docs/api/MOTION_PROJECTS.md).
-- Only the redacted script and the approved facts are kept. No prompt, travel record, file path or video.

CREATE TABLE motion_project (
    id               UUID        PRIMARY KEY,
    user_id          UUID        NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    request_id       UUID        NOT NULL,
    current_revision INTEGER     NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_motion_project_request UNIQUE (user_id, request_id),
    CONSTRAINT chk_motion_project_revision CHECK (current_revision >= 1)
);

-- Rows are inserted and deleted with their project, never updated.
CREATE TABLE motion_project_revision (
    project_id          UUID        NOT NULL REFERENCES motion_project(id) ON DELETE CASCADE,
    revision            INTEGER     NOT NULL,
    schema_version      INTEGER     NOT NULL,
    format              VARCHAR(32) NOT NULL,
    locale              VARCHAR(8)  NOT NULL,
    context_year        INTEGER     NULL,
    script_json         TEXT        NOT NULL,
    script_hash         CHAR(64)    NOT NULL,
    facts_json          TEXT        NOT NULL,
    facts_hash          CHAR(64)    NOT NULL,
    approved_facts_hash CHAR(64)    NOT NULL,
    time_zone_policy    VARCHAR(64) NOT NULL,
    rules_version       VARCHAR(64) NOT NULL,
    catalogue_version   VARCHAR(64) NOT NULL,
    content_bytes       INTEGER     NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (project_id, revision),
    CONSTRAINT chk_motion_revision_number CHECK (revision >= 1),
    CONSTRAINT chk_motion_revision_bytes CHECK (content_bytes > 0)
);
