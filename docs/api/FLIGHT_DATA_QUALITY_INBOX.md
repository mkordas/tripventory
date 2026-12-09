# Flight data quality inbox API (TV-040)

The flight data quality inbox surfaces deterministic data-quality findings across a user's saved flights and uncommitted CSV import rows. In the UI (`FlightQualityInboxDialog`), it is reachable from a compact banner on the CSV import card. Proposed corrections are stored separately in `flight_quality_issue.proposed_correction` and **never** mutate `flight_activity` until the user explicitly confirms them.

## Deterministic rule IDs

| `ruleId` | `severity` | What it detects | Proposed correction |
| --- | --- | --- | --- |
| `MISSING_AIRPORT` | `HIGH` | Uncommitted CSV row with unknown/invalid origin or destination IATA (`CSV_UNKNOWN_AIRPORT`), or saved flight referencing an airport missing coordinates (`AIRPORT_MISSING_COORDINATES`), missing current IATA (`AIRPORT_MISSING_IATA`), or deprecated/merged (`AIRPORT_DEPRECATED`). | None (user fixes reference/CSV input or dismisses). |
| `IMPOSSIBLE_DURATION` | `HIGH` | Non-cancelled flight with duration `< 10 min` (`DURATION_TOO_SHORT`), `> 24 h` (`DURATION_TOO_LONG`), implied ground speed `> 1,300 km/h` over `>= 200 km` (`SPEED_IMPLAUSIBLE`), or uncommitted CSV row with `INVALID_ROUTE_TIME` (`CSV_INVALID_ROUTE_TIME`). | None — timestamps are never shifted automatically. |
| `AMBIGUOUS_ZONE` | `MEDIUM` | Generic/fixed UTC offset zone where the airport has an IANA zone (`GENERIC_UTC_ZONE`), zone mismatch vs airport catalogue IANA zone (`ZONE_MISMATCH`), DST fall-back overlap on an unconfirmed flight (`DST_OVERLAP`), or uncommitted CSV row with invalid local time/zone/offset (`CSV_INVALID_TIME_ZONE`). | `ALIGN_AIRPORT_TIME_ZONE` when local wall-clock time resolves unambiguously in the airport's IANA zone and keeps `departure < arrival`. |
| `UNCONFIRMED_IMPORT` | `MEDIUM` | Saved flight still in `UNCONFIRMED` status (`UNCONFIRMED_CSV_FLIGHT`). | `CONFIRM_AS_COMPLETED` (past arrival, using scheduled times as actuals) or `CONFIRM_AS_PLANNED` (future arrival). |

Every `ruleId`, `detailCode`, and `proposedCorrection.summaryCode` is a deterministic identifier localized client-side across all 7 UI locales (`en`, `pl`, `de`, `es`, `fr`, `it`, `pt`).

## Endpoints

### `POST /api/v1/flights/quality-inbox/refresh`

Same query parameters and response as `GET`, but first re-evaluates the user's flights and CSV rows under the timeline lock and stores/reopens/auto-resolves findings (see below). The UI calls this when it opens the inbox.

### `GET /api/v1/flights/quality-inbox`

Pure read of the stored inbox (no evaluation, no writes). Call `refresh` first for current results.

Query parameters:
- `status`: `OPEN` (default), `RESOLVED`, `DISMISSED`, or `ALL`.
- `ruleId`: optional filter (`MISSING_AIRPORT`, `IMPOSSIBLE_DURATION`, `AMBIGUOUS_ZONE`, `UNCONFIRMED_IMPORT`).

(`refresh` only) Synchronizes deterministic findings for the authenticated user under the user's timeline lock:
- New findings are inserted as `OPEN`.
- `DISMISSED` issues remain `DISMISSED` while their data fingerprint is unchanged; if the underlying flight is edited and still violates the rule, the issue refreshes and reopens.
- `OPEN` issues whose underlying condition no longer holds (e.g. flight fixed via `PATCH /api/v1/flights/{flightId}` or soft-deleted) automatically transition to `RESOLVED` with `resolutionAction = "FIXED_EXTERNALLY"`.

Returns:
```json
{
  "openCount": 2,
  "resolvedCount": 1,
  "dismissedCount": 0,
  "countsByRule": {
    "MISSING_AIRPORT": 1,
    "IMPOSSIBLE_DURATION": 0,
    "AMBIGUOUS_ZONE": 0,
    "UNCONFIRMED_IMPORT": 1
  },
  "issues": [ ... ]
}
```

### `POST /api/v1/flights/quality-inbox/{issueId}/resolve`

Body (optional): `{ "applyProposedCorrection": true }` (defaults to `true`).

- When `applyProposedCorrection` is `true` and a `proposedCorrection` exists for a flight, applies the correction with `MANUAL_USER` provenance, checks timeline overlaps, increments `row_version`, records a `flight_change_audit` entry, and marks the issue `RESOLVED` with `resolutionAction = "APPLIED_PROPOSED_CORRECTION"`.
- When `applyProposedCorrection` is `false` (or no proposal exists), leaves `flight_activity` untouched and marks the issue `RESOLVED` with `resolutionAction = "MARKED_RESOLVED"`.
- For a `CSV_IMPORT_ROW` issue, resolving removes the broken row from its (uncommitted) import (`resolutionAction = "REMOVED_FROM_IMPORT"`); CSV findings only exist for the most recent uncommitted import batch.
- Returns `404` if the issue does not exist or belongs to another user; `409` if the issue is not `OPEN` or if applying the proposed correction would create a timeline overlap.

### `POST /api/v1/flights/quality-inbox/{issueId}/dismiss`

Body (optional): `{ "reason": "..." }` (max 500 characters).

- Transitions `OPEN` -> `DISMISSED` without modifying `flight_activity` or applying any proposed correction.
- Returns `404` for unknown/other-user issues; `409` if the issue is not `OPEN`.

### `POST /api/v1/flights/quality-inbox/{issueId}/reopen`

- Transitions `DISMISSED` -> `OPEN`, clearing `dismissReason` and `dismissedAt`.
- Returns `404` for unknown/other-user issues; `409` if the issue is not `DISMISSED`.
