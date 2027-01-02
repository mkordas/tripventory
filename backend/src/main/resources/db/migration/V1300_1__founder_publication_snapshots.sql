-- TV-1300: a published text owns the exact list of places it was approved with, and personal claims carry their evidence.
-- V1300 may already be applied, so it stays as it was.

-- 1. Publication snapshots. An edition is never changed once a revision points at it.
-- DRAFT is the list being edited (its id is the version editors compare); SUPERSEDED is a frozen earlier list.
ALTER TABLE founder_revision ADD COLUMN edition_id UUID REFERENCES founder_edition(id);
CREATE INDEX ix_founder_revision_edition ON founder_revision (edition_id) WHERE edition_id IS NOT NULL;

UPDATE founder_revision r SET edition_id = e.id
  FROM founder_edition e WHERE e.subject_id = r.subject_id AND e.state = 'PUBLISHED' AND r.state IN ('PUBLISHED', 'SCHEDULED');

-- Nobody can tell which list an earlier approval or schedule meant while a different list was being edited.
-- Those texts need a new approval. Nothing that is public today changes.
UPDATE founder_revision r SET state = 'WITHDRAWN', edition_id = NULL, row_version = row_version + 1, updated_at = now()
 WHERE r.state = 'SCHEDULED'
   AND EXISTS (SELECT 1 FROM founder_edition e WHERE e.subject_id = r.subject_id AND e.state = 'DRAFT')
   AND EXISTS (SELECT 1 FROM founder_revision w WHERE w.subject_id = r.subject_id AND w.locale = r.locale AND w.state IN ('DRAFT', 'APPROVED'));
UPDATE founder_revision r SET state = 'DRAFT', edition_id = NULL, approved_at = NULL, release_on = NULL, row_version = row_version + 1, updated_at = now()
 WHERE (r.state = 'SCHEDULED' AND EXISTS (SELECT 1 FROM founder_edition e WHERE e.subject_id = r.subject_id AND e.state = 'DRAFT'))
    OR (r.state = 'APPROVED' AND EXISTS (SELECT 1 FROM founder_subject s WHERE s.id = r.subject_id AND s.kind IN ('JOURNEY', 'COLLECTION')));

UPDATE founder_edition e SET state = CASE
    WHEN EXISTS (SELECT 1 FROM founder_edition d WHERE d.subject_id = e.subject_id AND d.state = 'DRAFT') THEN 'SUPERSEDED' ELSE 'DRAFT' END
 WHERE e.state = 'PUBLISHED';

-- 2. Editorial and first-hand statements are separate per field. An existing note is treated as first-hand until the founder
-- says otherwise, so it is shown only while the visit is proven.
ALTER TABLE founder_revision_text ADD COLUMN firsthand BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE founder_revision_text t SET firsthand = TRUE
  FROM founder_revision r JOIN founder_subject s ON s.id = r.subject_id
 WHERE r.id = t.revision_id AND s.kind = 'PLACE_TAKE';

-- 3. "Tested" says more than "visited": it needs the founder's own dated statement. Existing rows have none and stay hidden.
ALTER TABLE founder_mark ADD COLUMN attested_on DATE;
ALTER TABLE founder_mark ADD COLUMN detail VARCHAR(60) CHECK (btrim(detail) <> '');
UPDATE founder_mark m SET revoked_at = now()
 WHERE m.kind = 'WOULD_RETURN' AND m.revoked_at IS NULL AND EXISTS (
     SELECT 1 FROM founder_mark o WHERE o.owner_user_id = m.owner_user_id AND o.geo_entity_id = m.geo_entity_id
        AND o.kind = 'ONCE_IS_ENOUGH' AND o.revoked_at IS NULL);
CREATE UNIQUE INDEX ux_founder_mark_return ON founder_mark (owner_user_id, geo_entity_id)
    WHERE kind IN ('WOULD_RETURN', 'ONCE_IS_ENOUGH') AND revoked_at IS NULL;

-- 4. A check is bound to the catalogue value it confirmed, when the catalogue has one. NULL means an observation.
ALTER TABLE founder_fact_check ADD COLUMN source_version VARCHAR(64);
ALTER TABLE founder_fact_check ADD COLUMN scope_key VARCHAR(120);
UPDATE founder_fact_check SET scope_key = lower(regexp_replace(btrim(scope), '\s+', ' ', 'g'));
UPDATE founder_fact_check f SET revoked_at = now(), revoked_reason = 'RECHECKED'
 WHERE f.revoked_at IS NULL AND EXISTS (
     SELECT 1 FROM founder_fact_check n WHERE n.owner_user_id = f.owner_user_id AND n.geo_entity_id = f.geo_entity_id AND n.fact = f.fact
        AND n.scope_key = f.scope_key AND n.revoked_at IS NULL AND (n.published_at, n.id) > (f.published_at, f.id));
ALTER TABLE founder_fact_check ALTER COLUMN scope_key SET NOT NULL;
DROP INDEX ux_founder_fact_active;
CREATE UNIQUE INDEX ux_founder_fact_active ON founder_fact_check (owner_user_id, geo_entity_id, fact, scope_key) WHERE revoked_at IS NULL;

-- 5. Which proposed text the founder already took from a shipped draft pack. Taking it again changes nothing.
CREATE TABLE founder_pack_acceptance (
    owner_user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    pack VARCHAR(40) NOT NULL,
    item VARCHAR(80) NOT NULL,
    locale VARCHAR(2) NOT NULL CHECK (locale IN ('en', 'pl')),
    accepted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_user_id, pack, item, locale)
);

-- 6. The profile can group stories by subject and lead with one journey.
ALTER TABLE founder_subject ADD COLUMN topic VARCHAR(16) CHECK (topic IN ('PHOTOGRAPHY', 'GEAR', 'QUESTIONS', 'MILESTONE', 'YEAR'));
ALTER TABLE founder_subject ADD COLUMN featured BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE founder_subject ADD CONSTRAINT ck_founder_subject_topic CHECK (topic IS NULL OR kind = 'STORY');
ALTER TABLE founder_subject ADD CONSTRAINT ck_founder_subject_featured CHECK (NOT featured OR kind = 'JOURNEY');
CREATE UNIQUE INDEX ux_founder_subject_featured ON founder_subject (owner_user_id) WHERE featured;

-- 7. Who made a change, when an invited editor prepared it. NULL means the founder.
ALTER TABLE founder_audit ADD COLUMN actor_user_id UUID REFERENCES app_user(id) ON DELETE SET NULL;

-- 8. The landing page may use its own two lines instead of repeating the profile headline.
ALTER TABLE founder_revision_text DROP CONSTRAINT founder_revision_text_field_check;
ALTER TABLE founder_revision_text ADD CONSTRAINT founder_revision_text_field_check CHECK (field IN (
    'TITLE', 'INTRO', 'STORY', 'VERDICT', 'FIRST_IMPRESSION', 'SURPRISE', 'WOULD_CHANGE', 'EXPECTATIONS',
    'DETOUR', 'TIME_ALLOWANCE', 'BEST_FOR', 'INSIDER_TIP', 'VIEWPOINT', 'MEMORABLE_MOMENT', 'ADVICE', 'COSTS',
    'HEADLINE', 'CLOSING', 'LANDING_LEAD', 'LANDING_BODY'));

-- 9. A traveller can hide the founder's labels and notes, and dismiss his one-time hint, on every device.
CREATE TABLE founder_viewer_preference (
    user_id UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    hidden BOOLEAN NOT NULL DEFAULT FALSE,
    hint_dismissed BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
