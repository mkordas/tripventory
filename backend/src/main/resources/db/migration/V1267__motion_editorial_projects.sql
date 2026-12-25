-- TV-1267: Product-owner editorial Motion projects reusing TV-513 revisions and immutable approval records.
-- motion_project_revision remains append-only (never updated); approvals live in motion_editorial_revision_approval.

ALTER TABLE motion_project
    ADD COLUMN project_kind VARCHAR(32) NOT NULL DEFAULT 'PERSONAL',
    ADD COLUMN topic_ref    VARCHAR(64) NULL;

ALTER TABLE motion_project
    ADD CONSTRAINT chk_motion_project_kind CHECK (project_kind IN ('PERSONAL', 'EDITORIAL')),
    ADD CONSTRAINT chk_motion_project_topic_ref CHECK (
        (project_kind = 'PERSONAL' AND topic_ref IS NULL) OR
        (project_kind = 'EDITORIAL' AND topic_ref IS NOT NULL)
    );

ALTER TABLE motion_project DROP CONSTRAINT uq_motion_project_request;
ALTER TABLE motion_project
    ADD CONSTRAINT uq_motion_project_request UNIQUE (user_id, project_kind, request_id);

CREATE INDEX idx_motion_project_user_kind_updated
    ON motion_project (user_id, project_kind, updated_at DESC, id);

ALTER TABLE motion_project_revision
    ADD COLUMN fact_subjects TEXT NOT NULL DEFAULT '';

CREATE TABLE motion_editorial_revision_approval (
    project_id          UUID        NOT NULL,
    revision            INTEGER     NOT NULL,
    approved_by_user_id UUID        NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    script_hash         CHAR(64)    NOT NULL,
    facts_hash          CHAR(64)    NOT NULL,
    approved_facts_hash CHAR(64)    NOT NULL,
    manifest_hash       CHAR(64)    NOT NULL,
    approved_at         TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (project_id, revision),
    FOREIGN KEY (project_id, revision) REFERENCES motion_project_revision(project_id, revision) ON DELETE CASCADE
);
