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
