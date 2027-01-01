-- TV-1300: the founder's editorial layer. Strictly additive.
-- Stores only editorial intent and explicit publication decisions. Scores stay in current_sight_score and
-- current_airport_score, visits in visit_episode, flights in flight_activity; nothing here copies them.

CREATE TABLE founder_subject (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('PROFILE', 'PLACE_TAKE', 'JOURNEY', 'COLLECTION', 'STORY')),
    geo_entity_id UUID REFERENCES geo_entity(id),
    slug VARCHAR(80) CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    completed_on DATE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_founder_subject_place CHECK ((kind = 'PLACE_TAKE') = (geo_entity_id IS NOT NULL)),
    CONSTRAINT ck_founder_subject_slug CHECK ((kind IN ('JOURNEY', 'COLLECTION', 'STORY')) = (slug IS NOT NULL)),
    CONSTRAINT ck_founder_subject_journey CHECK ((kind = 'JOURNEY') = (completed_on IS NOT NULL))
);
CREATE UNIQUE INDEX ux_founder_subject_profile ON founder_subject (owner_user_id) WHERE kind = 'PROFILE';
CREATE UNIQUE INDEX ux_founder_subject_place ON founder_subject (owner_user_id, geo_entity_id) WHERE geo_entity_id IS NOT NULL;
CREATE UNIQUE INDEX ux_founder_subject_slug ON founder_subject (owner_user_id, kind, slug) WHERE slug IS NOT NULL;

CREATE TABLE founder_revision (
    id UUID PRIMARY KEY,
    subject_id UUID NOT NULL REFERENCES founder_subject(id) ON DELETE CASCADE,
    locale VARCHAR(2) NOT NULL CHECK (locale IN ('en', 'pl')),
    revision INT NOT NULL CHECK (revision > 0),
    state VARCHAR(12) NOT NULL CHECK (state IN ('DRAFT', 'APPROVED', 'SCHEDULED', 'PUBLISHED', 'SUPERSEDED', 'WITHDRAWN')),
    row_version BIGINT NOT NULL DEFAULT 0,
    -- Set for a translation. It stops being shown as soon as the text it translates is no longer the live one.
    translated_from UUID REFERENCES founder_revision(id) ON DELETE SET NULL,
    release_on DATE,
    approved_at TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_founder_revision UNIQUE (subject_id, locale, revision),
    CONSTRAINT ck_founder_revision_schedule CHECK (state <> 'SCHEDULED' OR release_on IS NOT NULL),
    CONSTRAINT ck_founder_revision_approved CHECK (state NOT IN ('APPROVED', 'SCHEDULED', 'PUBLISHED') OR approved_at IS NOT NULL)
);
CREATE UNIQUE INDEX ux_founder_revision_working ON founder_revision (subject_id, locale) WHERE state IN ('DRAFT', 'APPROVED');
CREATE UNIQUE INDEX ux_founder_revision_scheduled ON founder_revision (subject_id, locale) WHERE state = 'SCHEDULED';
CREATE UNIQUE INDEX ux_founder_revision_published ON founder_revision (subject_id, locale) WHERE state = 'PUBLISHED';

-- Typed fields, one row each. The application also rejects a field that its subject kind does not use.
CREATE TABLE founder_revision_text (
    revision_id UUID NOT NULL REFERENCES founder_revision(id) ON DELETE CASCADE,
    field VARCHAR(24) NOT NULL CHECK (field IN (
        'TITLE', 'INTRO', 'STORY', 'VERDICT', 'FIRST_IMPRESSION', 'SURPRISE', 'WOULD_CHANGE', 'EXPECTATIONS',
        'DETOUR', 'TIME_ALLOWANCE', 'BEST_FOR', 'INSIDER_TIP', 'VIEWPOINT', 'MEMORABLE_MOMENT', 'ADVICE', 'COSTS',
        'HEADLINE', 'CLOSING')),
    body VARCHAR(6000) NOT NULL CHECK (btrim(body) <> ''),
    PRIMARY KEY (revision_id, field)
);

-- Members of a collection or stops of a journey. Each published edition is frozen.
CREATE TABLE founder_edition (
    id UUID PRIMARY KEY,
    subject_id UUID NOT NULL REFERENCES founder_subject(id) ON DELETE CASCADE,
    edition INT NOT NULL CHECK (edition > 0),
    state VARCHAR(12) NOT NULL CHECK (state IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED')),
    published_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_founder_edition UNIQUE (subject_id, edition)
);
CREATE UNIQUE INDEX ux_founder_edition_state ON founder_edition (subject_id, state) WHERE state IN ('DRAFT', 'PUBLISHED');

CREATE TABLE founder_edition_item (
    edition_id UUID NOT NULL REFERENCES founder_edition(id) ON DELETE CASCADE,
    position INT NOT NULL CHECK (position > 0),
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    day_no INT CHECK (day_no BETWEEN 1 AND 366),
    -- A journey may return to the same place. A collection may not list it twice.
    repeatable BOOLEAN NOT NULL,
    PRIMARY KEY (edition_id, position)
);
CREATE UNIQUE INDEX ux_founder_edition_item_place ON founder_edition_item (edition_id, geo_entity_id) WHERE NOT repeatable;
CREATE INDEX ix_founder_edition_item_place ON founder_edition_item (geo_entity_id);

CREATE TABLE founder_mark (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    kind VARCHAR(20) NOT NULL CHECK (kind IN (
        'BEEN_THERE', 'FOUNDERS_PICK', 'PERSONAL_FAVORITE', 'WOULD_RETURN', 'ONCE_IS_ENOUGH', 'REALITY_CHECK',
        'TRAIL_TESTED', 'DRONE_TESTED', 'AIRPORT_TESTED', 'ON_MY_RADAR')),
    observed_month DATE CHECK (extract(day FROM observed_month) = 1),
    published_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_founder_mark_activity CHECK (kind NOT IN ('TRAIL_TESTED', 'DRONE_TESTED') OR observed_month IS NOT NULL),
    -- An aspiration never carries a date, so it cannot disclose a planned trip.
    CONSTRAINT ck_founder_mark_radar CHECK (kind <> 'ON_MY_RADAR' OR observed_month IS NULL)
);
CREATE UNIQUE INDEX ux_founder_mark_active ON founder_mark (owner_user_id, geo_entity_id, kind) WHERE revoked_at IS NULL;

CREATE TABLE founder_fact_check (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    fact VARCHAR(20) NOT NULL CHECK (fact IN (
        'PARKING_PRICE', 'TICKET_PRICE', 'OPENING_HOURS', 'ACCESS_ROUTE', 'TRAIL_CONDITION', 'LOUNGE_ACCESS', 'TRANSFER_TIME')),
    scope VARCHAR(120) NOT NULL DEFAULT '',
    checked_value VARCHAR(200) NOT NULL CHECK (btrim(checked_value) <> ''),
    source VARCHAR(500) NOT NULL CHECK (btrim(source) <> ''),
    checked_on DATE NOT NULL,
    valid_until DATE NOT NULL,
    published_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    revoked_reason VARCHAR(16) CHECK (revoked_reason IN ('VALUE_CHANGED', 'SOURCE_REMOVED', 'CONFLICT', 'WITHDRAWN', 'RECHECKED')),
    CONSTRAINT ck_founder_fact_window CHECK (valid_until >= checked_on),
    CONSTRAINT ck_founder_fact_revocation CHECK ((revoked_at IS NULL) = (revoked_reason IS NULL))
);
CREATE UNIQUE INDEX ux_founder_fact_active ON founder_fact_check (owner_user_id, geo_entity_id, fact, scope) WHERE revoked_at IS NULL;

-- A figure or the country list is public only while its row exists. The value itself is always read live.
CREATE TABLE founder_public_metric (
    owner_user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    metric VARCHAR(16) NOT NULL CHECK (metric IN ('COUNTRIES', 'CONTINENTS', 'AIRPORTS', 'COUNTRY_MAP')),
    released_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_user_id, metric)
);

-- Who changed what. Never stores the text.
CREATE TABLE founder_audit (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    action VARCHAR(24) NOT NULL,
    target_id UUID,
    at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_founder_audit_owner ON founder_audit (owner_user_id, at DESC);

-- A traveller's own plan. Copying a published journey fills it in; it keeps no link to the source.
CREATE TABLE travel_plan (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    request_id UUID NOT NULL,
    request_digest VARCHAR(64) NOT NULL,
    title VARCHAR(160) NOT NULL,
    starts_on DATE NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_travel_plan_request UNIQUE (user_id, request_id)
);
CREATE INDEX ix_travel_plan_user ON travel_plan (user_id, starts_on, id);

CREATE TABLE travel_plan_stop (
    plan_id UUID NOT NULL REFERENCES travel_plan(id) ON DELETE CASCADE,
    position INT NOT NULL CHECK (position > 0),
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    planned_on DATE NOT NULL,
    PRIMARY KEY (plan_id, position)
);
