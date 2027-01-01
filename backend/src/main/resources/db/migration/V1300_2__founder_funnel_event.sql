-- TV-1300: one more optional aggregate counter. It stays rejected until telemetry.funnels.founder-event-approved is set.
ALTER TABLE funnel_counter DROP CONSTRAINT funnel_counter_event_check;
ALTER TABLE funnel_counter ADD CONSTRAINT funnel_counter_event_check CHECK (event IN (
    'onboarding_shown',
    'onboarding_first_flight_added',
    'onboarding_first_country_marked',
    'onboarding_completed',
    'import_started',
    'import_preview_shown',
    'import_commit_succeeded',
    'import_commit_abandoned',
    'feature_opened_explore',
    'feature_opened_sets',
    'feature_opened_flights',
    'feature_opened_road_trips',
    'feature_opened_wrapped',
    'feature_share_created',
    'feature_opened_founder'
));
