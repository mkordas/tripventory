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
