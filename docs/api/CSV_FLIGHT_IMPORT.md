# CSV flight import API

User-scoped staged CSV import workflow for flights (`TV-025`, `TV-039`). Every imported flight is staged for review first and committed as `UNCONFIRMED` (never silently marked `COMPLETED`).

Spreadsheet exports may use commas or semicolons. The first nonblank record must match a supported layout. A recognized comma header takes precedence. Use the same separator throughout the file and quote values containing that separator or line breaks. For example, paste these two lines into the CSV import to preview one date-only flight.

```csv
Date;From;To;Flight_Number
2019-05-09;FRA;KRK;LH1363
```

## Endpoints

All endpoints require an authenticated user and are scoped to `currentUser.requireUserId()`.

| Method | Path | Purpose | Idempotency |
| --- | --- | --- | --- |
| `POST` | `/api/v1/imports/flights/csv/preview` | Validate and stage up to 5,000 CSV data rows (max 5 MB). The layout is detected from the header row (see "Supported layouts"). | Re-uploading the exact same CSV (`SHA-256` match for the user) while that batch is still unfinished returns it with `reused: true` (the UI says the review is being continued). Once a batch is `COMMITTED`, the same file creates a fresh batch, so rows already in the travel log are flagged `DUPLICATE` / `ALREADY_IMPORTED` (or are importable again if the flights were deleted). |
| `GET` | `/api/v1/imports/flights/csv/{batchId}` | Read a staged or committed batch preview. | Safe / read-only. Used by clients to resume an open batch across restarts. |
| `POST` | `/api/v1/imports/flights/csv/{batchId}/review` | Apply one or more row decisions (`keep: true` -> `READY`, `keep: false` -> `SKIPPED`). | Re-sending the same decisions is idempotent. Previously reviewed rows (`reviewed = true`, state `READY` or `SKIPPED`) can be updated before commit. Rejected with `409 Conflict` if the batch is already `COMMITTED` or a target row is not reviewable. |
| `POST` | `/api/v1/imports/flights/csv/{batchId}/reset-review` | Reset all reviewed pending rows (`READY`/`SKIPPED` with `reviewed = true`) back to `REQUIRES_REVIEW`. | Idempotent on uncommitted batches. Rejected with `409 Conflict` if the batch is already `COMMITTED`. |
| `POST` | `/api/v1/imports/flights/csv/{batchId}/commit` | Commit all `READY` rows into the user's timeline as `UNCONFIRMED` flights. | Idempotent under sequential retries and concurrent requests (serialized by the per-user timeline lock and row-level `FOR UPDATE`). Re-committing an already `COMMITTED` batch returns `200 OK` with zero duplicate flights. |
| `POST` | `/api/v1/imports/flights/csv/{batchId}/confirm-flown` | Confirm up to 100 selected timed rows with user-entered actual times, or affirm all past file times with `affirmFileTimes: "ALL_PAST"` and `expectedEligibleCount`. Returns one `ConfirmedChangeDto` (`TV-331`). | Both modes require a caller-generated `confirmationId` UUID. Reuse it only for the same request; exact retries transition nothing, while the same ID with different content returns `409`. Use a new ID when affirming a newly refreshed set. Duplicate, foreign, ineligible, stale-row, changed-count and overlap requests roll back the whole request with `409 Conflict`. |

## Issue structure and source-row references

For a committed row, the full preview also provides the current linked `flightStatus` when available. Reloading after flight correction distinguishes `COMPLETED` from `UNCONFIRMED` without replaying the commit.

Each row in `CsvImportPreview.rows` carries `rowNumber` (1-indexed CSV line number; first data row is `2`), `originalRow`, `state`, `reviewed`, `flightNumber`, and `issues`:

```json
{
  "code": "TIMELINE_OVERLAP",
  "message": "Row 4 overlaps CSV row(s) 2",
  "sourceRowNumber": 4,
  "relatedRowNumbers": [2],
  "relatedActivityId": null
}
```

- `DUPLICATE_IN_FILE`: exact duplicate of an earlier row in the same CSV (`relatedRowNumbers` contains the first matching row number).
- `ALREADY_IMPORTED`: exact match of an active (non-soft-deleted) flight already in the user's travel log (`relatedActivityId` contains the existing activity ID).
- `AMBIGUOUS_EXISTING_FLIGHT`: same flight number, route and local departure date as an active flight with a different time (`relatedActivityId` contains the existing activity ID; marked `REQUIRES_REVIEW`).
- `TIMELINE_OVERLAP`: overlaps one or more earlier staged CSV rows (`relatedRowNumbers`) and/or an existing active timeline activity (`relatedActivityId`); marked `INVALID` (refused: cannot be kept, only removed). Times are never shifted automatically.
- `ORIGIN_AIRPORT_NOT_VALID_ON_DATE` / `DESTINATION_AIRPORT_NOT_VALID_ON_DATE` (`TV-223`): the IATA code was shared by two airports on that local date (cutover day), is retired (for example `VDA` after 2019-03-31) or the airport closed before it, with the cited source in the message; marked `INVALID`. Other dates resolve to the airport that held the code that day (a 1996 `HKG` row is stored against Kai Tak).
- `IMPLAUSIBLE_DURATION`: duration < 10 min, > 24 h or implied speed > 1,300 km/h over >= 200 km; marked `INVALID`.

Only rows that can actually be committed are ever `READY`/keepable; `REQUIRES_REVIEW` is reserved for `AMBIGUOUS_EXISTING_FLIGHT` (possible duplicate of a saved flight).

## Limits and verification

- Maximum file size: 5 MB (`5_000_000` characters).
- Maximum data rows per batch: 5,000 (airport lookups are cached per code and date within one preview).
- Verified with PostGIS Testcontainers integration tests (`FlightCsvImportIntegrationTest`: source-row references, batch keep/skip, idempotent retry/reset, concurrent/repeated commit, 1,000-row batch, and CORS preflight) and shared client unit tests (`CsvImportReviewLogicTest`, `UiStringsTest`).


## Removing broken rows

`POST .../review` with `keep: false` on an `INVALID` row moves it to `SKIPPED` and marks it `removed: true` (column `skipped_invalid`). Removed rows can never be kept and survive `reset-review`; the flight data check stops reporting them. `keep: true` on an `INVALID` row is rejected with `409`.


## Supported layouts (`TV-252`, `TV-253`)

`CsvSchemaDetector` matches the header row (case-insensitive, BOM ignored) and the preview reports it as `sourceSchema`. An unrecognised header is rejected with `400` naming the supported layouts.

| `sourceSchema` | Header columns used | Notes |
| --- | --- | --- |
| `NATIVE` | the nine template columns (`flight_number`, `origin_iata`, ... `scheduled_arrival_offset`) | Unchanged: exact local time + IANA zone + offset, flight number required. |
| `MYFLIGHTRADAR24` | `Date`, `Flight number`, `From`, `To`, `Dep time`, `Arr time`, optional `Duration` | The IATA code is read from the end of `From`/`To` (`Warsaw / Chopin (WAW/EPWA)`). Times are airport-local; zones come from the airport catalogue and the arrival day is the one whose length best matches `Duration`. |
| `OPENFLIGHTS` | `Date`, `From`, `To`, `Flight_Number` | No clock times, so every row is `DATE_ONLY`. |
| `FLIGHTY` | `Date`, `Airline`, `Flight`, `From`, `To`, `Gate Departure (Scheduled)`, `Gate Arrival (Scheduled)`, optional `Canceled` | Combines `Airline` + `Flight`, falls back to actual/take-off/landing timestamps when scheduled times are blank, preserves overnight arrival dates, and flags `Canceled` rows as `INVALID` (`CANCELED_FLIGHT`). |
| `APP_IN_THE_AIR` | `Airline`, `Flight`, `From`, `To`, `Departure`, `Arrival` (or split `From`/`Origin`, `To`/`Destination`, `Departure Date`, `Departure Time`, `Arrival Date`, `Arrival Time`) | Supports both combined and split date/time AITA exports; rows without clock times stay `DATE_ONLY`. |

Codes are resolved with the dated lookup of `TV-223`, so a 1996 `HKG` row is stored against the airport that held it that day.

`DATE_ONLY` rows (`timePrecision: "DATE_ONLY"`, `departureLocal`/`arrivalLocal` are plain dates) are used whenever clock times are absent, or present but unplaceable (no flight number, or an airport without a time zone; the row carries the informational issue `TIMES_NOT_USED_DATE_ONLY`). They never get a made-up time, occupy no timeline window and commit as `COMPLETED` historical flights (the only status a date-only flight can have, `TV-250`; your batch review is the confirmation) with an optional flight number. Unlike timed rows, they are therefore not `UNCONFIRMED`. Their arrival date is not in the export: it is the departure date, or the next day when the arrival clock time is earlier, so an overnight flight without times may show the wrong arrival day. A date-only row dated after tomorrow is `INVALID` (`FUTURE_FLIGHT_WITHOUT_TIME`). Their duplicate key is flight number (or none) + route + date: a numbered repeat in the file is `DUPLICATE` (`DUPLICATE_IN_FILE`; an unnumbered repeat needs review), a saved date-only flight is `ALREADY_IMPORTED`, and a timed flight with the same number/route/day is `AMBIGUOUS_EXISTING_FLIGHT`.

Field problems of third-party rows use `INVALID_DATE`, `INVALID_ORIGIN`, `INVALID_DESTINATION`, `INVALID_FLIGHT_NUMBER`, `INVALID_DEPARTURE_TIME`, `INVALID_ARRIVAL_TIME`, and `CANCELED_FLIGHT`.

## RFC-5545 `.ics` flight import (`TV-253`)

Staged calendar flight import shares the same review/duplicate/overlap/dated-airport pipeline with mandatory passenger-identity confirmation before commit (`requiresPassengerConfirmation: true`).

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/v1/imports/flights/ics/preview` | Parse RFC-5545 `VEVENT` blocks (`IcsFlightExtractor`), skip non-flight events, and stage flight events (`sourceSchema: "ICS"`). Extracts optional `passengerHint` from `ATTENDEE` or `DESCRIPTION`. |
| `GET` | `/api/v1/imports/flights/ics/{batchId}` | Read staged or committed `.ics` batch preview. |
| `POST` | `/api/v1/imports/flights/ics/{batchId}/review` | Apply row keep/skip/remove decisions. |
| `POST` | `/api/v1/imports/flights/ics/{batchId}/reset-review` | Reset pending reviewed rows. |
| `POST` | `/api/v1/imports/flights/ics/{batchId}/confirm-passenger` | Record mandatory passenger-identity confirmation (`confirmed`, optional `passengerName`). |
| `POST` | `/api/v1/imports/flights/ics/{batchId}/commit` | Commit `READY` rows (`ICS_IMPORT`) using existing confirmation. With `passengerConfirmed: true`, the normalized `passengerName` must match the saved confirmation. Commit cannot grant or change consent. Unconfirmed or mismatched assertions return `409 Conflict`; an exact retry of a committed batch returns the existing result. |
| `POST` | `/api/v1/imports/flights/ics/{batchId}/confirm-flown` | Confirm selected timed rows or all past file times after commit, using the same request contract and `ConfirmedChangeDto` result as the CSV endpoint. | Uses the same `confirmationId` replay contract as CSV. Ineligible, stale-row, changed-count and overlap requests roll back with `409 Conflict`. |

## Compact views and row pages (`TV-326`)

Large batches (up to 5,000 rows) can be driven without loading every row at once. The views below never call the full preview read and never return original line text.

- `?view=compact` on `POST .../preview`, `.../{batchId}/review`, `.../{batchId}/reset-review` and `.../{batchId}/commit` (CSV and ICS) returns `CsvImportCompactView`: `batchId`, `status`, `sourceSchema`, `requiresPassengerConfirmation`, `passengerConfirmed`, `passengerConfirmedName`, `reused`, `totalRows` and `countsByState`. Without the parameter the existing full payload is returned unchanged. Any other `view` value is `400 Bad Request`.
- `GET .../{batchId}/rows?state=&cursor=&limit=` pages rows by row number. `state` is one of `READY`, `INVALID`, `DUPLICATE`, `REQUIRES_REVIEW`, `SKIPPED`, `COMMITTED` (optional). `cursor` is the last row number already seen (omit for the first page). `limit` defaults to 30 and is capped at 100. The response is `{batchId, rows, nextCursor}`; `nextCursor` is null on the last page.
- Each row carries `rowNumber`, `state`, `reviewed`, `removed`, the parsed fields, `timePrecision`, `passengerHint`, `issues`, and `activityId`, `flightStatus` and `rowVersion`. `activityId` and `flightStatus` are set once the row is committed. `rowVersion` increases on every change to the row (review, reset, commit). It has no original line.
- Review decisions also apply to a `READY` row that has never been reviewed, so it can be skipped and later reselected. `INVALID`, `DUPLICATE`, removed and committed rows stay immutable: a decision for them returns `409 Conflict` and the whole request is rolled back.
- Unknown `state` values and `limit` outside 1–100 are `400 Bad Request`. Another account's batch is `404 Not Found`.
