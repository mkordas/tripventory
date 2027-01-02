# Flight Pulse

From Overview or Flights, open the saved segment. Preserve FlightHeaderCard and its airport actions. Below the route, prioritize an operational change and action, then evidence and uncertainty. Keep the existing FlightConnectionNotice with the onward segment. Aircraft history belongs below urgent changes. Use the same reading order on wide screens.

| Need | Existing owner | Extension | Reason |
|---|---|---|---|
| Schedule and facts | FlightActivityRepository → FlightApi → SavedFlightOption | read-time comparison | keep manual edits, row versions and audit authoritative |
| Station | FlightDetailTimes and FlightProviderTimes | observation on explicit refresh | private display without copying the board |
| Connections | ConnectionAnalyzer and FlightConnectionNotice | deadline margins | distinguish available time from transfer effort |
| Monitoring | AeroDataBoxClient | shared reservation at admission | Journey-only mode keeps its own strict ceiling |
| Personal history | completed saved segments | private projection | no country, TP or Live Moments writes |

The reverse path stays in the existing correction editor and flight service. Never feed an estimate into DEPARTED or LANDED. Do not copy GPS, booking references or device identifiers into shared flight observations. Board and radar remain no-store.

## Local evidence and limits

Run `bash scripts/flight-pulse-cost.sh` with the repository Gradle distribution and JDK 21. The independent simulator uses four threads and one concurrent in-memory ledger. It models [T−24h, departure) at five-minute ticks with a fake one-unit read, a synthetic cap of 2500 and no retry. Webhook assumes validated coverage of the final two hours. Subscription units and fees are unknown. Multiply measured units by the contracted rate, then add any subscription fees.

```
mode | 1/1 | 10/1 | 100/1 | 100/100 (attempts/units)
OFF | 0/0 | 0/0 | 0/0 | 0/0
ECONOMY | 15/15 | 15/15 | 15/15 | 1500/1500
WEBHOOK | 7/7 | 7/7 | 7/7 | 700/700
DISRUPTION | 19/19 | 19/19 | 19/19 | 1900/1900
EXHAUSTED | 0/0 | 0/0 | 0/0 | 0/0
NAIVE | 288/288 | 2880/2880 | 28800/28800 | 28800/28800
```

The simulator is independent of the worker. FlightPulseIntegrationTest separately races two admission instances in PostgreSQL. There is no additional budget. Manual detail reads still use existing provider settings and can consume quota. The app drops its private projection on loss of access, account or history replacement. Only recent readings under five minutes feed the list. A changed estimate cannot move the next scheduled departure. Acknowledging an estimate stays in memory.

The rotation rule requires confirmed continuity and a valid turn range. No feed, learned model, calibrated percentages, interval publication or push delivery is enabled. Deadline calculations need a known deadline and total effort. Below zero even in the best case suggests a missed deadline, crossing zero indicates high risk, under 15 minutes of guaranteed slack is tight. Recovery uses a three-minute buffer to limit oscillation. These are engineering thresholds without passenger outcome validation.

## Verification and rollback

Under a planned segment, open the deadline calculator. Select a deadline, its date and time in the indicated airport zone and a minimum and maximum total effort. Enter separate paths for check-in, bag drop, gate or onward bookings. For the current gate, bag drop and check-in, use the departure zone and count from now. For a connecting gate open the onward segment. For car pickup and other destination bookings use the arrival zone and the arrival estimate or plan. The calculator compares absolute instants and shows the most restrictive complete path. It rejects ambiguous clocks. Save settings persists validated inputs against this precise owned row revision. Unsaved fields disappear on closing. Link the onward flight to compare its origin cutoffs against the incoming arrival. It does not import, contact or edit reservations.

The offline calibration evaluator groups licensed observations by occurrence and takes the last eligible forecast at each horizon. Its provisional guard requires 500 training and 200 holdout occurrences, at least 100 matched provider estimates, 80% availability, improved schedule MAE and no regression against the provider on paired rows. The minimum sizes limit unstable small cohorts. For the nominal 80% interval the tolerance is five percentage points, about two standard errors for 200 independent examples. Mean class calibration error must be ≤0.05 and multiclass Brier ≤0.45 (below the uniform baseline of 2/3). These are proposed gates, not evidence of real performance. The output is disconnected from publication. Re-evaluation returns no distribution on a failed gate.

Default `TRIPVENTORY_AERODATABOX_ENABLED=false`, quota 0 and no extra Pulse allocation. Retain the existing Journey limits and switches. Do not enable a shared plan solely to test this branch. Before operator activation, confirm entitlement, permitted cache scope, retention and approved quota. Rotate the existing API key through the deployment secret manager with the adapter disabled, validate the mock contract and revoke the superseded key. Disabling the adapter affects all its consumers. Roll back the client and server revisions together if needed. Leave additive migration V1292 in place during rollback. Stop the job, delivery and feed first. Retain the quota ledger for its full window.

The detail service checks ownership and revision again after a lookup, including cache hits. Only the private response carries segmentVersion. The shared cache holds public data. The client also checks the active controller revision before applying success or failure, and ignores a late older revision even when it has a newer receipt time.

## Data ownership and expiry

| Owner | Purpose | Removal |
|---|---|---|
| FlightPulseStore, pulse_watch | private per-segment consent, onward link, effort ranges and local cutoffs | owner reset, archive deletion or flight cascade. A changed row, trash or non-planned status invalidates use immediately |
| PulseWorker, pulse_occurrence and pulse_change | shared public leg and field history | visibility under five minutes for current data. History requires licensed retention of 1–167 hours. Cleanup drops orphan occurrences and expired observations |
| FlightPulseStore, pulse_device | private token bound to the first-party session | explicit removal, session deletion, invalid token, revoked session cleanup or 30-day ceiling |
| PulseDelivery, pulse_delivery | per-device retry lease | owner changes, expiry after five minutes, terminal response and FK cascades |
| PulseQuota, pulse_attempt | operation and weighted debit under a stable public occurrence and billing scope | 745 hours. Account changes cannot refund attempts |

The authenticated API under `/api/v1/flights/pulse` returns no-store responses. GET reads a batch of up to 256 scheduled segments, GET /{id}?before= reads twenty changes in descending order, POST /{id} requires segmentVersion and preferences revision, POST /devices binds the registration and DELETE /devices/{id} removes it. No reader calls the provider. Explicit refresh reuses the existing detail-times endpoint. A planned watch with fresh shared data uses that snapshot before considering a new read. Unresolved operating numbers do not merge. No PNR, owner ID, device token, photo URL or filed route belongs in the shared payload.

## Operational gates

All settings below are Spring properties under `tripventory.pulse`. No enabled settings, secrets, paid subscriber or real device registration ship here.

1. With written rights to reuse and store observations set shared-use-approved and retention-hours. The normalized feed additionally requires feed-key (at least 32 bytes). POST /internal/flight-pulse/signal requires X-Pulse-Signature, Base64 of HMAC-SHA256 of the entire UTF-8 body. Limit ingress size at the edge to 16 KiB. Match the exact public key number|origin|destination|localDate|departureInstant|arrivalInstant. PulseSignal.observed is epoch milliseconds. Future, stale or non-increasing observations cannot overwrite a reading. Omission retains station data. Clear explicitly withdraws it. Only pass rotations with verified aircraft continuity and a licensed turnaround distribution. No scraping or automatic subscription purchase.
2. Background reads require the existing adapter outside Journey-only mode plus entitlement, monitoring, a stable scope shared across all replicas, and positive daily, billing, background, per-flight, per-endpoint and manual limits in approved Tier 2 equivalents. Keep the sum inside the existing contract. The 24-hour and 744-hour windows roll. The manual ceiling conservatively includes other non-worker calls. Detail, flight plan and delay calls reserve 1, 2 and 3 units. The same charge commits once before network I/O. The ledger fails closed. Leave the existing adapter pacing, reserve, Retry-After and backoff intact. Disable monitoring to stop automated reads. Also disable delivery and remove the feed key to stop ingress and dispatch.
3. At scale zero use the backend image in an isolated Cloud Run Job with run-once enabled, one task, bounded timeout, no platform retry and the same database, billing scope and secret references. The entry point expires old rows, polls up to four due occurrences, drains up to eight deliveries and closes the Spring context. The standalone deploy/gcp/pulse module defaults to no scheduler. It targets an existing job via OAuth and creates a paused scheduler only when configured. Grant its dedicated invoker only run.jobs.run for that job. Validate missed ticks, concurrent invocations, a killed worker and expired leases against a fake adapter before operator activation.
4. Delivery requires delivery=true, device permission and an active owner session. FCM uses fcm-project and workload identity with messaging permission. Android release builds need tripventory.pulseMessaging=true and matching Firebase resources. The optional Firebase Messaging Android SDK uses the Apache-2.0 Firebase Android distribution. Validate transitive licenses, Firebase data processing terms and signed release compatibility before enabling. Auto-init and analytics are disabled. For iOS provision the bundle, extension, APNs entitlement and PulseAPNsEnabled Info flag. Configure apple-team, apple-topic, apple-key-id, Base64 DER apple-pkcs8 and the appropriate apple-sandbox value. For Web supply vapid-subject, vapid-public and Base64 DER vapid-pkcs8 plus the corresponding public key in the pulse-vapid meta element on HTTPS. Web Push uses RFC 8291 with a fresh P-256 sender key per message and only approved vendor origins. Rotate vendor credentials through the secret manager. Never log payloads, subscription endpoints, headers or keys.
5. Check tripventory.flight.provider.operations and tripventory.pulse.delivery by low-cardinality outcome. An accepted response is transport acceptance only. Inspect aggregate weighted spend and queue age without reading private records.

```sql
SELECT operation, count(*) AS attempts, sum(units) AS units
FROM pulse_attempt WHERE attempted_at > now() - interval '24 hours' GROUP BY operation;
SELECT count(*) AS due, max(now() - due_at) AS oldest FROM pulse_occurrence WHERE due_at <= now();
SELECT count(*) AS queued, max(now() - due_at) AS oldest FROM pulse_delivery WHERE due_at <= now();
```

## Verification boundaries

Use FlightPulseFeedTest for the inbound scenario, FlightPulseTransportTest for local encryption and redaction, FlightPulseIntegrationTest for lease fencing, quotas, device expiry and owner isolation. Native reminders follow the saved departure, skip elapsed times and are reconciled on app sync. ActivityKit starts in the app, subscribes to token changes, and routes APNs updates to the linked flight. Signed device delivery, a provider-native subscription lifecycle, global cross-device settings, calibrated online percentages and comparison with settled forecasts are not verified by these tests. No live vendor calls or environment activation are part of validation.

## Aircraft Radar

Open a saved timed flight under Flights or Overview, enable monitoring for that segment and use the existing status refresh. Expand **Where is my plane?** below passenger actions. Selecting a row emphasizes its estimated route locally. The expanded radar opens the existing 3D globe. Switch to 2D for a flat route overview or expand the sphere for style controls. Recent flights defaults to three, offering one, three or five capped by available completed flights. Other statuses stay visible. Choices never trigger provider work. Up to five preceding movements come from the licensed registration response.

An occurrence follower spends at most 750 ms of its request budget waiting for publication, apart from database and scheduling latency. Only one waiter probes per replica and occurrence. A registration lease follower returns immediately after a cache check. Busy reads carry radarPending and any permitted history. The same session drives both panels. A pending manual response restarts the existing batch effect with backoff from 400 ms to two seconds for 15 seconds, extended only by timestamped pending confirmations to at most 30 seconds total for both dates, then ordinary refresh cadence resumes. Backgrounding or losing connectivity cancels the effect. The batch reads the authorized occurrence and public cache in one query. The existing worker retains resolved history subject to revision, active watch and lease checks. Neither path invokes the provider for a follower.

The foreground session owns one batch reader. Transient errors preserve the last authorized observation and retry after 1, 2, 4, up to 48 seconds with up to 25% jitter. Retry-After (seconds or HTTP date) sets a lower bound. Success resets the backoff. Empty results remove missing watches. Access denial also invalidates the remembered manual response and cancels in-flight detail work. A separate monotonic deadline expires even during a ten-second batch call. A null result or permanent client error ends monitoring and clears stale observations. Retry restarts the batch without a provider request. Successful monitoring then returns to the ordinary one-minute cadence.

Cache losers read lease and movements from one PostgreSQL snapshot. The worker visits pending rows in circular UUID order, up to 128 per pass, skips live leases, fences publication by revision and active access, and persists empty results too. A missing required previous day gets 15 seconds from the first fetch. Batch and settlement use statement time. The write checks validity again at publication and compares the original reading, lease, watch and revision. If expired, only prior retained history can survive, without positions, operational indices, rotations or predictions. The 1, 3 or 5 limit applies only to completed legs. The selected leg supports airport local time and UTC. Expiry and provider backoff are distinct from an empty movements array. A completed cache projection carries the same earliest-source retention deadline as a stored result. Assignment age, status age and measurement age each have their own cutoff. Neither a gate change nor the history display limit renews a marker or forecast.

The six-hour lookback is an operational connection window, independent of stored history. A 06:10 departure checked at 00:10 local can require the previous date for a 23:55 arrival when Both lacks a connection. A first check at 06:05 ordinarily does not require that date. Compare actual instants at local midnight, including DST. Use the original number observation time for both leader and observer. Never request another day for visual completeness.

The existing Direct registration read requests location. The optional position carries coordinates, reportedAtUtc in epoch milliseconds and, when provided, heading in degrees. Its storage follows the licensed Pulse observation and cache retention. Activation requires permission for position storage and display. The client only draws the aircraft for a unique fresh airborne observation, never from a timetable. A provider timestamp cannot be replaced with a refresh time. The marker expires after five minutes. The nose uses reported track or the initial bearing to the destination. The remaining line is an estimate from the measured point. Other lines represent airport pairs, never a measured track. The onward summary ends at the passenger’s destination and stops at breaks in continuity. No device position or personal trip is used to locate the aircraft.

The history filter uses completed segments in the active session and normalized registration. It counts duplicate imports once by number, route and departure instant when all fields are known. Missing tail history suppresses first-aircraft claims. It never writes to the collection.

The existing signed signal remains a zero-HTTP source. A gate-only patch keeps rotation evidence independently of the forecast. A replacement assignment clears the association and pending tail deliveries. The first assignment is silent. New clients use optional radar details. The automatic path stops at two attempts, including manual attempts already consumed. Legacy rotations stay oldest first and retain scheduled buffer semantics. Displayed margin uses scheduled departure minus expected stand arrival minus typical turnaround. Its lower bound uses latest arrival and longest turn. The upper bound uses earliest arrival and shortest turn. Neither changes official times. A provider arrival takes precedence over a fresh v1 arrival prediction for onward risk.

### Provider and rights

Reviewed the [Direct contract](https://doc.aerodatabox.com/docs/openapi-direct-v1.json), [pricing](https://aerodatabox.com/pricing/), [coverage](https://aerodatabox.com/data-coverage/) and [terms](https://aerodatabox.com/terms/) on 2026-12-31. Flight Status single day is Tier 2. Direct lists 2 units, Tier 3 lists 6. The default host is api.aerodatabox.com. A marketplace account needs separate verification. No paid subscription or coverage is inferred. Registration, tracking and actual gate times vary independently. Use a revised arrival as a stand time only when later than a separate runway time. A scheduled arrival alone cannot establish slack.

PulseWorker holds the occurrence lease for both manual and background refresh. The existing DetailTimes adapter matches number, date and airports. Radar requires a unique match on the normalized designator, airports, local service day and both UTC schedule endpoints within ten minutes. The Direct FlightContract does not provide a stable common occurrence identifier. Unknown operator status allows matching but cannot qualify a turnaround cohort. IsCodeshared does not establish a common operating number, so it cannot authorize a registration read. Admission counts previous attempts within that tolerance for the same designator and ports across schedule edits. This affects the ledger only. Watches and private results remain distinct. Migration V1292_2 backfills retained occurrence rows. Previously orphaned debits can only be matched by exact occurrence UUID. Drain older writers before enabling. Within six hours it may request GET /flights/reg/{registration}/{dateLocal} with dateLocalRole=Both and withLocation=true, omitting the optional plan. The previous local date is eligible only for a missing connection when the six-hour stand window extends across midnight in the origin airport zone. Both already includes a flight arriving after midnight. An existing active, scheduled or arrived leg stops this extension. Both days share the attempt limit and each row retains its own fetch time. There is no public registration lookup. Observations span at most 48 hours before the segment. Missing or ambiguous evidence can leave history without a forecast.

V1292_3 keeps an anonymous billing association between the occurrence UUID and the hash of the exact matched provider departure instant and destination-local scheduled arrival. The ledger also requires the same normalized number, ports and billing scope. A number lookup confirming a correction records that association even when a registration cache hit costs nothing. Imports at 0, +8 and +16 minutes can all match the same provider schedule at +8. They share the original ceiling without joining watches. With no common provider observation and no retained occurrence identity, a chain of nearby schedules alone cannot prove identity. No transitive merge is attempted. Match rows are purged with the billing ledger after 745 hours. Apply V1292_1 through V1292_3 before enabling any reader.

V1292_1 adds a public cache by approved billing scope, normalized registration, day and query shape. A conditional upsert serializes acquisition across replicas. The lease lasts 150 seconds and publication requires the current token. No transaction spans HTTP. Positive entries last five minutes, empty results ten minutes and errors five to seven minutes with jitter. The existing client handles Retry-After, authentication and local pacing. The Pulse expiry job removes expired entries. The occurrence reading is separately governed by Pulse retention. The standard terms cap storage at the earliest applicable limit including seven days, shorter response directives and end of purpose. Do not rely on identifier or personal-entry exceptions to retain movement histories. Do not activate if the contract requires shorter lifetimes than these controls support.

### Activation and rollback

Use synthetic HTTP in FlightPulseIntegrationTest.numberToRegistrationToSharedReading. No key is required. Production activation additionally requires all existing Pulse and non-Journey provider gates, approved shared use, and these Spring properties under tripventory.pulse.

| Property | Default | Meaning |
|---|---|---|
| radar | false | Enables registration reads only |
| radar-units | 0 | Approved cost per registration read |
| tier-two-units | 1 | Weight of a local equivalent across the existing ledger, must match radar-units for activation |
| radar-limit | 5 | Lifetime attempts per Pulse occurrence, allowed range 1–5 |
| radar-budget | 0 | Rolling 744-hour Radar sublimit, strictly below background |
| turns | empty | Approved airport, operator-code, exact model, source, sample, valid-until and low/typical/high minutes |

Use a consistent billing unit across the entire window. Never change units against an unconverted ledger or mix accounting versions across replicas. Roll out the additive migration and readers with Radar disabled. Drain previous writers before activation. Old replicas may omit optional details on refresh. No universal turnaround fallback exists. Only one matching cohort with a named source, a current expiry, confirmed operator, airport, model, ordered bounds and at least 30 observations is eligible. This minimum is a policy floor. Validate the calibration separately before activation. Disable radar first to roll back, retain the attempt ledger and migration, then drain the cache. Existing provider operations still consume their normal budget. Inspect tripventory.flight.provider.operations, tripventory.pulse.radar by result and pulse_attempt totals grouped by operation. Never label metrics with flight or user identifiers.

### Cost and availability

Run bash scripts/flight-pulse-cost.sh with JDK 21. RADAR_UNITS=2 and RADAR_MODEL_BUDGET=40000 are synthetic defaults. PULSE_MODEL_BUDGET defaults to 40000 shared units. The CSV reserves Pulse capacity first. It assumes fifteen ordinary reads per occurrence and one or fifty passengers sharing them. Missing assignments and hits add zero, cold adds one, midnight two. The error scenario requests six and applies both the five-attempt ceiling and the modeled sublimit. The legacy one-unit simulator follows the CSV. These are capacity projections, not observed coverage or invoices. Direct monthly tiers listed at review were Starter 40,000 units ($19), Growth 400,000 ($99) and Scale 4,000,000 ($499). Included consumption reduces headroom. There is no assumed marginal dollar price. Reserve existing workloads before sizing any sublimit.

The optional availability study is off. With rights approval, preselect 100 distinct monitored occurrences without selecting for successful matches. At T−6h, T−3h, T−90m and T−30m aggregate existing authorized Pulse reads by no attempt, attempted without answer, no assignment, no reliable predecessor and matched. Keep the denominator 100 per horizon, report missing stand times separately and discard temporary links. Do not trigger requests or retain raw histories for this study.

Unverified areas include real carrier coverage, contract-specific response directives, native accessibility, large text on devices, actual track rendering and full multi-replica failure recovery. The current localhost evidence is synthetic and cannot establish those properties.


### Evidence clocks and reproduction

A provider fix uses location.reportedAtUtc. The Direct lastUpdatedUtc field excludes position updates. Assignment confirmation, per-leg fetch, operational update, prediction issue and retention deadline are independent. A measured fix is current only for ages in [0, 300000) milliseconds with an unambiguous active leg and current assignment. Stale status can suppress prediction without invalidating the fix. Conversely a missing or expired position alone cannot invalidate fresh independent stand evidence. An estimated arrival beyond the next scheduled departure makes the continuation uncertain and does not disprove the current fix. Multiple airborne reports or contradictory confirmed times suppress the marker. Only v0 may infer a predecessor from display order. A confirmed stand arrival remains reusable across a subsequent cancellation for the same aircraft. Decision v1 indexes the predecessor and active leg in oldest-first order after duplicate resolution and conflict checks across the full response. Cache hits preserve the original clocks. Expired operational results may expose a restricted historical projection until the retention deadline. No commercial storage, display or cross-user entitlement is inferred from the public schema.

Run with JDK 21, Docker/PostGIS and synthetic data only.

```sh
./gradlew :backend:test --tests '*FlightPulse*' --tests '*AeroDataBoxDetailTimesTest' --tests '*AeroDataBoxClientTest' :shared:jvmTest --tests '*FlightPulse*'
TRIPVENTORY_RADAR_STILLS="$PWD/composeApp/build/reports/tests/radar" ./gradlew :composeApp:jvmTest --tests '*FlightRadarTest' --rerun
bash scripts/flight-pulse-cost.sh
```

The two-replica loopback test coldConcurrentWatchersUseOneHttpPair expects 50 responses from one number HTTP and one registration HTTP, two debits and four synthetic units. The test resolves pending followers through batch before comparing the 50 answers. slowLeaderDoesNotHoldFiftyOwners adds 50 separate owners, a 4.3 second loopback delay and a second occurrence using the same public key. JDBC counts cover worker, quota, cache and counted batch statements. They exclude fixture setup and repository queries from the number adapter. loopbackErrorsAndDenialsChargeOnlyAdmittedAttempts exercises HTTP errors, malformed JSON, socket timeout and refused admission. The model separately exercises a disabled deduplicator with 50 HTTP attempts. The full-day scenario and this single cold burst have different denominators. Browser checkpoints flight-radar-wide, flight-radar-phone and flight-radar-compact belong to flight-provider-times. The screenshot controller accepts only PRs targeting the default branch. The Chromium report keeps the three synthetic flight-radar PNGs and the gate checkpoints with a manifest.tsv under e2e-artifacts when running in GitHub Actions without an explicit screenshot request. JVM renders are separate from device and browser evidence.

singleWatcherCost provides the one-owner control. The instrumented SQL update identifies the publisher thread. Observer p95 excludes that thread. JDBC execution time is summed across threads, HTTP timing covers loopback handlers and the publication timestamp is taken at the reading update before commit. The Playwright pending test separately records simulated publication to batch and batch to visible Compose content. These clocks cannot be added to estimate production latency.

### Radar verification on devices

Use the existing verification jobs with no provider key. The synthetic host renders PulseRotation with the session clock fixed at 17:35 UTC. Its route, measurement and personal history are in memory. It does not initialize the account or the flight API.

- Run `./gradlew verifyAndroidDevice -Ptripventory.androidOnly=true` on a connected emulator. FlightRadarDeviceTest uses 360 and 412 dp content widths on the same display and a separate native density pass (file prefix radar-0). Check inbound, empty history, swap, unavailable data, parked aircraft, location controls, 3D to 2D and back, and the expanded history row. When the Android test runner supplies additionalTestOutputDir, look under androidApp/build/reports/radar for the captured panels.
- On a Mac run `bash scripts/run-ios-xcode-tests.sh`. Open the Radar attachments in the xcresult for testRadarShowsMeasuredPositionAndReturnsToHistory. Check safe areas, the full-screen globe, return, expanded history and the 200% Compose font scale launch. This checks layout in a native simulator, not the system Dynamic Type bridge. The synthetic launch argument is only handled in Debug.
- Run `bash scripts/run-web-e2e.sh --tests '*FlightsWebE2ETest.pulse reads*'` with the production Wasm distribution. Verify three requests across the manual actions, the style menu and zoom, Escape, reopening and closing, and switching projections. Use the existing screenshot registry for capture.
- Inspect the originals before sign-off. The app uses the existing dark theme. Emulator assertions do not certify screen readers or substitute for a physical device review.
