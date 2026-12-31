# Flight Pulse

From Overview or Flights, open the saved segment. Preserve FlightHeaderCard and its airport actions. Below the route, prioritize an operational change and action, then evidence and uncertainty. Keep the existing FlightConnectionNotice with the onward segment. Aircraft history belongs below urgent changes. Use the same reading order on wide screens.

| Need | Existing owner | Extension | Reason |
|---|---|---|---|
| Schedule and facts | FlightActivityRepository → FlightApi → SavedFlightOption | read-time comparison | keep manual edits, row versions and audit authoritative |
| Station | FlightDetailTimes and FlightProviderTimes | observation on explicit refresh | private display without copying the board |
| Connections | ConnectionAnalyzer and FlightConnectionNotice | deadline margins | distinguish available time from transfer effort |
| Monitoring | AeroDataBoxClient | isolate simulated demand | durable Journey reservation only applies in journeyOnly mode, ordinary detail admission is local |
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

This does not certify multi-replica admission. There is no Pulse background worker or additional budget. Manual detail reads still use existing provider settings and can consume quota. The app drops its private projection on loss of access, account or history replacement. Only recent readings under five minutes feed the list. A changed estimate cannot move the next scheduled departure. Acknowledging an estimate stays in memory.

The rotation rule requires confirmed continuity and a valid turn range. No feed, learned model, calibrated percentages, interval publication or push delivery is enabled. Deadline calculations need a known deadline and total effort. Below zero even in the best case suggests a missed deadline, crossing zero indicates high risk, under 15 minutes of guaranteed slack is tight. Recovery uses a three-minute buffer to limit oscillation. These are engineering thresholds without passenger outcome validation.

## Verification and rollback

Under a planned segment, open the deadline calculator. Select a deadline, its date and time in the indicated airport zone and a minimum and maximum total effort. Enter separate paths for check-in, bag drop, gate or onward bookings. For the current gate, bag drop and check-in, use the departure zone and count from now. For a connecting gate open the onward segment. For car pickup and other destination bookings use the arrival zone and the arrival estimate or plan. The calculator compares absolute instants and shows the most restrictive complete path. It rejects ambiguous clocks. Its input belongs to the current detail composition and disappears on closing, leaving or changing scope. It does not import, contact or edit reservations.

The offline calibration evaluator groups licensed observations by occurrence and takes the last eligible forecast at each horizon. Its provisional guard requires 500 training and 200 holdout occurrences, at least 100 matched provider estimates, 80% availability, improved schedule MAE and no regression against the provider on paired rows. The minimum sizes limit unstable small cohorts. For the nominal 80% interval the tolerance is five percentage points, about two standard errors for 200 independent examples. Mean class calibration error must be ≤0.05 and multiclass Brier ≤0.45 (below the uniform baseline of 2/3). These are proposed gates, not evidence of real performance. The output is disconnected from publication. Re-evaluation returns no distribution on a failed gate.

Default `TRIPVENTORY_AERODATABOX_ENABLED=false`, quota 0 and no extra Pulse allocation. Retain the existing Journey limits and switches. Do not enable a shared plan solely to test this branch. Before operator activation, confirm entitlement, permitted cache scope, retention and approved quota. Rotate the existing API key through the deployment secret manager with the adapter disabled, validate the mock contract and revoke the superseded key. Disabling the adapter affects all its consumers. Roll back the client and server revisions together if needed. No schema rollback or account data migration is required.

The detail service checks ownership and revision again after a lookup, including cache hits. Only the private response carries segmentVersion. The shared cache holds public data. The client also checks the active controller revision before applying success or failure, and ignores a late older revision even when it has a newer receipt time.
