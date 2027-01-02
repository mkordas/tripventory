# Anonymous product funnels - privacy design dossier (TV-716)

**Status:** PROPOSED; normative implementation contract for TV-717 and release gate for TV-718. No live collection is authorized by this document. Applies [owner decisions](OWNER_DECISIONS.md) OP-02, OD-07, OD-08 and OD-31. Existing backend-only PII-free operational metrics remain independent. No new dependency, provider, cost, identity policy or public share tracking is approved.

## 1. Purpose and measurement limits

Measure coarse first-party event volumes for onboarding, import and feature adoption. A client submits one independent increment with body `{"event":"<allowlisted name>"}`. The server assigns the UTC receipt day. No account, device, session, sequence or deduplication identifier is transmitted. Only aggregate counters are retained in the metric store. The ingestion path still processes transport metadata; neither anonymity of the entire process nor impossibility of linkage is claimed.

A report may compare event counts within the same closed ISO week (e.g. import successes / import starts). These are **event-volume ratios**, not user conversion, retention, unique users, cohorts, a sequential funnel or causal evidence. Cross-week completions, repeated attempts, consent timing, delivery loss and abuse can produce ratios above 100%; never clamp them or infer drop-off by subtraction. Display the numerator/denominator and limitations; suppress the ratio if either operand is suppressed, missing or zero. Do not rank individuals, infer geography, segment, or join with account data. Use moderated first-session usability tests for actual time-to-first-fact and conversion questions ([First 90 Seconds](../product/NEXT_HORIZON_FIRST_90_SECONDS.md)); no new tracking to measure these.

## 2. Consent and client lifecycle

- Proposed legal basis for optional ingestion: freely given, specific, informed, unambiguous consent (GDPR Art. 6(1)(a), Art. 7). TV-718 must document applicability of GDPR/ePrivacy and local implementing law (including storage/access under Art. 5(3)), transport/security processing bases, transparency and proportionate evidence of consent. Do not assume consent automatically satisfies every obligation or that aggregate storage removes upstream obligations. See [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj) and [ePrivacy Directive](https://eur-lex.europa.eu/eli/dir/2002/58/oj). A switch to another legal basis or new data use requires separate review and owner approval.
- Default off; no pre-ticked controls, account sync, backfill, conditional access, dark patterns or repeated prompts after decline. TV-717 provides an optional, dismissible choice before the first eligible onboarding event, separate from sign-in, and an equally easy Settings toggle. Explain the exact purposes, data, limitations, retention, withdrawal and transport metadata. Decline/dismiss proceeds identically to the atlas; no consent or decline event. Onboarding events before opt-in are not measured.
- Persist only local purpose/schema version and explicit local choice (no identifier, no timestamp or remote consent log). Unknown, corrupt, missing or outdated consent, reinstall/storage reset, or material purpose/schema change is off until renewed. Exclude from OS/cloud backup or fail closed on restore; never inherit consent from another account. On sign-out/account switch reset choice and ephemeral state, drop pending work; next account requires its own explicit choice. An unowned shared browser profile is not evidence of another person's consent. Restored opt-in is informational only: each new app session starts with dispatch disabled until explicitly enabled in Settings, including after a failed withdrawal/reset or backup restore. The stored choice suppresses repeat onboarding prompts. TV-718 must independently qualify any future persistent reactivation policy. TV-718 must establish whether this minimal evidence is sufficient; otherwise stay off pending a privacy-preserving approved design.
- Keep consent checks at event generation and at dispatch; serialize withdrawal/account changes against dispatch. On withdrawal immediately clear pending events, cancel in-flight sends where possible and prevent any new dispatch, including delayed callbacks. An already accepted or in-transit request cannot reliably be recalled; explain this without promising retroactive deletion. No persistent queue or replay across launches, no offline backfill.
- Use bounded, ephemeral, best-effort delivery, at most one network attempt per eligible event; drop on timeout, offline, cancellation or ambiguous result. No automatic retries (including HTTP library retries and redirects). Never delay user actions or propagate failures into product flows. No telemetry about telemetry. No request for consent/config just to discover whether collection is active: use an existing non-identifying public capability/build configuration or disabled default; missing/stale/invalid configuration fails closed.
- Independent client capability and server `telemetry.funnels.enabled=false` by default; production flag and capability can only be enabled after TV-718. Server switch is authoritative, checked before ingestion; 404 disables sending for the current run. Re-enabling does not backfill. Non-production/demo/fixtures/E2E cannot send production telemetry; tests use fakes or isolated test stores.

## 3. Closed candidate event allowlist and exact triggers

The initial candidate set below is closed. TV-717 implements only this set (sharing event optional, disabled pending explicit TV-718 approval); TV-718 approves the final subset before activation. Unknown names reject. An event contains no other payload. All triggers require consent and the capability at the time of the transition. No events from public shared-snapshot viewers, sample/demo data, automatic background sync or test accounts/environments.

| Event | Trigger and counting unit | Group |
|---|---|---|
| `onboarding_shown` | First actual source chooser presentation after opt-in during a first-run flow; once per flow, never a returning-user atlas visit | onboarding |
| `onboarding_first_flight_added` | First successfully committed, confirmed actual flight in that onboarding flow; no planned/proposal/duplicate-only or failed save | onboarding |
| `onboarding_first_country_marked` | First successful explicit actual manual country mark in the flow, respecting separate manual-marking opt-in; no inferred country or duplicate | onboarding |
| `onboarding_completed` | First transition from onboarding into personal atlas with at least one newly confirmed actual fact from that flow (any supported source); no demo, planned-only, unresolved-only or empty import | onboarding |
| `import_started` | One explicit user-initiated CSV/ICS/GPX import attempt, not simply reopening a screen; no source dimension | import |
| `import_preview_shown` | First actual reviewable staged preview in that attempt; no loading/error/empty placeholder | import |
| `import_commit_succeeded` | First successful durable commit of at least one accepted new record in that attempt; partial success counts once, duplicates/no-op/failed commit do not count | import |
| `import_commit_abandoned` | Explicit dismissal of a displayed preview before any successful commit; no backgrounding, crash, timeout, auth handoff, retryable failure or transient navigation; mutually exclusive with success for the same attempt | import |
| `feature_opened_explore` | Explicit foreground navigation to Explore, once per entry | feature |
| `feature_opened_sets` | Explicit foreground navigation to Sets, once per entry | feature |
| `feature_opened_flights` | Explicit foreground navigation to Flights list, once per entry | feature |
| `feature_opened_road_trips` | Explicit foreground navigation to Road trips, once per entry | feature |
| `feature_opened_wrapped` | Explicit foreground navigation to Wrapped, once per entry | feature |
| `feature_share_created` | OPTIONAL: one successful explicit creation of a new revocable aggregate share snapshot by its owner, not copy/open/retry/view/revoke; no link/target/recipient. Disabled until individually approved | feature |
| `feature_opened_founder` | OPTIONAL (TV-1300): explicit foreground navigation to a public founder page, once per entry; no page name, journey, place or Studio work. Own switch `telemetry.funnels.founder-event-approved`, disabled until individually approved | feature |

Emit from shared Kotlin application/navigation transitions or confirmed outcomes, not composable rendering, state observation, refresh, re-entry by recomposition, automatic default tab selection, lifecycle resume or deep-link preview. Use in-memory per-flow/attempt transition guards (never transmitted or persisted); repeated intentional attempts count separately. No promise of exactly-once across restart or failed delivery. Auth remains mandatory for atlas and account writes (OD-31); this transport must not create guest capture or bypass auth. Respect current import confirmation/identity and epistemic rules. Feature entry counts are not feature users.

### Candidate extensions (not allowlisted)

For a separate owner/security decision, consider the following only if the corresponding real UI exists, the metric answers a specific product question and a revised consent/schema is approved. TV-717 must reject these names now. Do not add dimensions, identifiers or tracking SDKs.

| Candidate | Product question / proposed unit |
|---|---|
| `onboarding_source_chooser_shown` | Source-choice reach; currently covered by onboarding_shown, prefer rename over double count |
| `onboarding_first_fact_confirmed` | First actual personal fact across all sources; once per flow |
| `onboarding_world_reveal_shown` | First personal World Reveal, not demo or placeholder |
| `import_failed` | Terminal failed attempt, not every retry; no reason/text |
| `import_no_eligible_records` | Terminal attempt with no accepted new records; no row count or reason |
| `feature_opened_collections` | Explicit distinct collections surface, if distinct from Sets |
| `feature_opened_trophies` | Explicit trophy surface |
| `feature_opened_rarity` | Explicit rarity surface |
| `feature_opened_insights` | Explicit insights surface |
| `wrapped_export_succeeded` | Successful user-requested export; no format, content or destination |

No Gmail/AI/source-specific, share-view, passive tracking or public-snapshot events. Do not infer demand for features not yet shipped. Approve only the smallest useful subset; revisit utility and disable collection if it cannot support a decision.

## 4. Ingestion, transport and abuse boundary

TV-717 contract: proposed `POST /api/v1/telemetry/funnels`, dedicated first-party no-credentials transport and narrowly matched security chain ahead of existing session/OIDC filters. No auth, cookies, referrer, correlation/tracing propagation or account context; never reuse an authenticated API client. Web: credentials omit, no-referrer, no redirects, restrictive CORS for approved origins if cross-origin; do not treat CORS as bot authentication. Native: no shared cookie jar/auth interceptors or retry plugins. No new domain/provider needed; validate actual browser/platform behavior, including automatic User-Agent, Origin and infrastructure metadata. The server must not resolve an identity even if unsolicited credentials arrive; reject such requests generically without retaining values. No change to other protected routes or public snapshot contract.

- Strict JSON object with exactly one string property `event` from the exact enum, case-sensitive. Reject duplicate keys, trailing JSON, null, arrays, nested values, unknown fields and names; no lenient coercion. Limit body to 256 bytes before parsing, including chunked requests; reject compressed request bodies; enforce HTTP method, content type and bounded read time. Never echo untrusted input.
- Enabled: 204 after successful atomic increment, 400 malformed/schema/credential violation, 413 oversized, 415 unsupported content type/encoding, 429 limited, 503 temporary inability to ingest. Disabled/unapproved: 404 without storage or parsing; 405 for unsupported method when enabled. No response counts, user data or identifiers; `Cache-Control: no-store`. Client drops all non-2xx, disables dispatch for current run on 404 or 429; no retry on any response. Uniform generic errors.
- No arbitrary strings in metrics labels or logs, including rejected event names; use only fixed operational outcome categories, no per-request payload/header/identity/time logs on this path. Error handlers, request/body loggers, access logs, tracing, exception reporters, DB audit/statement logs, reverse proxies, load balancers, Cloud Run/platform logging, APM and crash tooling must be assessed end-to-end. Prevent export to third parties and unintended joins. Disable/exclude telemetry request logging before durable storage where supported; document unavoidable platform metadata and minimal access/retention, maximum proposed 24 h for narrowly justified security metadata, independent legal basis/access and no join. If platform cannot enforce an approved boundary, production remains off.
- Transport necessarily observes source IP/timing and may receive browser/native metadata; no application-level collection/derivation/persistence except strictly ephemeral abuse controls. No IP/geo-IP in counters; no identity resolution. Never persist raw or hashed IP for analytics. Any trusted-ingress IP limiter is bounded, in-memory only, with short TTL, no labels/logs, no untrusted forwarded header keys. Rate limiting is security processing, not evidence of distinct people. Shared networks/NAT and distributed clients limit accuracy.
- Require bounded global ingress/concurrency/request-body budgets plus per-source limiting (proposed starting limits: 30/min/source, 300/min/service, bounded burst and key capacity; calibrate in isolated tests and approve actual limits at TV-718). Per-instance limits alone are insufficient under autoscaling: enforce a deployment-wide cost/traffic bound via approved existing ingress/capacity controls, fail closed when unavailable. No new paid service without approval. Use bounded DB concurrency, timeouts, overflow-safe nonnegative counters, no unbounded queues. Saturation drops counts, not product availability. Rate limits cannot guarantee authenticity; do not use these metrics for rewards, billing or security decisions. Test spoofed headers, key churn, multi-instance flood and kill switch under load.

## 5. Storage and retention

Dedicated bounded counter table, no raw-event table, no join keys or timestamp finer than UTC day:

`funnel_counter(period_type, period_start, event, count bigint, PRIMARY KEY(period_type, period_start, event))`

Constrain period_type to DAY/WEEK, event to exact implemented enum, count nonnegative, date nonnull, WEEK start to Monday UTC. One atomic increment per accepted request using server UTC date (not client time); transaction uses one assigned receipt day and cannot insert a sealed/purged historical day. No per-event UUID, created_at/updated_at, user/account FK or arbitrary labels. Maximum rows bounded by event count and retention. Use Flyway V717 and existing modular backend/JDBC patterns; no code/migration in TV-716.

Proposed retention: daily rows at most 35 UTC calendar days including current day (delete dates before current UTC date minus 34 days); weekly aggregates at most 13 calendar months from ISO week end (exclusive Monday after week), purge expired rows at the boundary. Publish completed weeks only. At/after UTC Monday closure, materialize the previous full week's count once from daily rows while retaining daily rows for short operational retention; never add a weekly total to itself. Do not expose overlapping daily rows in reports. Coordinate ingest/closure using DB transaction/locking so no late writes enter sealed weeks; an ambiguous late increment is dropped. Use a single logical daily maintenance job (transactional DB coordination across instances), deterministic replacement of not-yet-sealed weeks, immutable finalized weeks and atomic rollback on errors. No per-person state; operational maintenance checkpoint may contain only job/period state and time, no event or request metadata. Seal absent/zero weeks explicitly in job state. After sealing, no recomputation from partially purged daily rows. If outage exceeds available complete daily data, withhold incomplete weeks, never reconstruct invented totals; expired daily rows must still purge. On restart or restore run purge/closure before reports or collection, never resurrect expired data or mutate already published totals. Verify calendar boundaries, leap year, UTC midnight/Monday, multi-instance execution, crash/retry, missed runs, overflow, sealed-week races and idempotence.

Hard delete expired counters; maintenance runs daily, exposes fixed operational status/last successful run and alerts on stale/failing purge, no data payload. Fail closed for collection/reporting on retention SLA breach until repaired. Report eligibility applies expiry even if physical deletion fails. Backup/restore/WAL, replicas and logs require approved bounded retention and purge/restore evidence; prefer exclusion where practical. Do not claim individual erasure from a backup or unlimited retention is harmless. No persistent report exports/caches beyond source expiry; default no export, no external recipients.

OD-08 account deletion is unchanged: counters have no account key and must not introduce one for erasure. Withdrawal stops future sending; already aggregated counts cannot be reliably attributed or removed individually. TV-718 must confirm whether retained aggregates are sufficiently anonymous and whether residual transport/security data can be subject to rights requests; handle that under its separate approved lifecycle, not by joining to counters. Do not assert GDPR exemption merely because there is no explicit ID.

## 6. Reporting and residual risk

Report only fixed, disjoint, finalized ISO weeks within retention through a restricted internal operator surface (no public/client API, no raw SQL dashboard for routine operators, no raw daily cells). Proposed minimum count k=20 per event/week: show only eligible counts >=20; display all absent, zero and smaller cells identically as withheld. No exact suppressed totals, arbitrary time windows, daily/monthly/all-time overlapping aggregates, drilldowns, cohort slices, cumulative views, differencing or ratios with suppressed operands. A week is immutable once published; never re-release corrected values as a second version. If disclosure or abuse is suspected, withhold the entire affected week; no replacement report that enables subtraction. No routine operator access to raw data, restrict maintenance access separately and audit access with fixed administrative metadata, never event payloads. Privileged infrastructure access remains a residual risk.

| Risk | Assessment and mitigation |
|---|---|
| Linkage through transport/time/account actions | Possible even without explicit IDs; isolate transport/logs, no joins or identity lookup; audit actual infrastructure |
| Low counts / rare behavior | k counts events, not people; 20 increments may be one actor. No k-anonymity or differential-privacy claim; withhold if contextual risk remains, especially during small beta or known cohorts; TV-718 may require a higher threshold or no collection |
| Differencing | Only finalized disjoint weeks; no overlapping rollups/live reads/revisions, no totals that reconstruct hidden cells |
| Malicious or repetitive events | Bounds limit cost, not trustworthiness; indicative counts only, no individual or business-critical inference |
| Cross-dataset re-identification | No common IDs/dimensions; restrict raw access and correlation, consider operator knowledge and traffic observations at approval |
| Consent and coverage bias | Opt-in population, incomplete delivery, cross-period attempts; no extrapolation to all users |
| Backup/log leakage | Separate lifecycle and production evidence; blocked until approved |

## 7. TV-717 implementation acceptance (required, docs-only here)

1. Shared pure Kotlin typed event/transition model and fake transport tests for each allowlisted event and negative cases; exact enum drift test, optional share disabled until explicit approval. Reject candidate extensions.
2. Verify consent default/off/dismiss/renewal, settings and onboarding parity, lifecycle/reset/account switching, withdrawal versus concurrent dispatch, offline/restart and ambiguous delivery; no backfill, retry or persistent event buffer. All seven locales, accessibility, keyboard, 200% font and no forced tour.
3. Verify recomposition, navigation, duplicate saves, partial imports, failed/abandoned/resumed attempts, auth handoff, demo/test exclusion and public shared snapshots. Use existing flow transitions, not a second onboarding engine.
4. HTTP integration tests for exact schema, duplicate keys, unknown names/fields, fuzz, content limits, methods, codes, disabled flag, CORS/preflight, unsolicited credentials and no regression of auth boundaries. MockEngine plus browser/network inspection and native checks for no auth/cookie/referrer/trace propagation; no product failure on telemetry outage.
5. PostgreSQL/Testcontainers concurrency and constraints tests; maintenance and retention cases in section 5; no personal fields or per-event rows. Fixed report suppression below/at/above threshold, zero/missing, ratio >100%, no overlapping queries and authorization tests. No reports before finalized weeks.
6. Abuse/load tests and bounded multi-instance configuration; log-capture tests on success/failure including malicious name/body/header, no echo or raw metadata. Confirm no event labels in backend operational metrics. Use only synthetic fixtures/fake transports and isolated environments.
7. Verify `scripts/check.sh backend '*Metric*'` and `scripts/check.sh composeApp '*Telemetry*'` plus affected auth/import/navigation tests, Web smoke and relevant native transport tests. Document test evidence and residual platform items; no production enablement.

## 8. TV-718 production approval (external configuration required)

Record owner and security/privacy approval of final exact event subset (sharing off unless separately approved), metric purpose, notice/consent/evidence and jurisdiction/legal basis, actual report threshold and risk assessment, retention/backup controls, operator access, abuse/cost budgets and infrastructure data-flow diagram. Record actual deployment configuration and synthetic end-to-end evidence of headers, access logs/traces/error paths, retention and restore, kill-switch and opt-out, access controls and production isolation. Assess small-population/known-cohort risk, provider metadata, rights/deletion and whether a DPIA or additional assessment is required; complete if applicable. Confirm no additional provider/cost without approval.

Activation sequence: deploy disabled, test synthetic environment, verify production configuration without real user collection, record signed-off decisions, then enable both server and client capability under controlled rollout. Rollback disables server immediately, disables client capability, drops pending events and retains/purges only under approved policy. No data until approval; if any mandatory evidence/control cannot be achieved, keep off and record blocker. Reassess upon schema/purpose/infrastructure change or disclosure incident; no silent expansion.

## 9. Open owner decisions

- Approve consent proposal and privacy/legal review evidence, not a blanket legal conclusion.
- Approve k=20 as a minimal event-count screen, not proof of anonymity; approve 35-day/13-month retention and actual backup policy, report access and abuse budgets.
- Approve final event subset, particularly whether share creation is needed. Default share event remains disabled. Candidate extensions in section 3 are outside current allowlist and need separate approval.
