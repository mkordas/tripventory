# Personal archive API

All three endpoints require an authenticated account. Export and erasure derive the
account from the session; neither accepts an account ID. The archive can contain
private trips, timestamps and GPS tracks. Use a disposable account with synthetic
data for examples. Do not attach real exports to issues or PRs.

| Method and path | Contract |
|---|---|
| `GET /api/v1/account/export?format=json\|zip` | Defaults to JSON; unsupported formats return 400. A successful response is an attachment named `tripventory-archive-YYYY-MM-DD.json` or `.zip` using the UTC date, with `Cache-Control: no-store`. |
| `POST /api/v1/account/archive/validate` | Send the **JSON archive**, not the ZIP. Returns the validation result; read `valid` rather than treating HTTP success as a valid archive. This is a structural check only: it neither imports records nor changes the signed-in account. |
| `DELETE /api/v1/account` | **Destructive.** Synchronously erases the signed-in account's scoped data and server-side sessions. Returns `erasedAt`, `erasedUserId` and `deletedCounts` with `Cache-Control: no-store`. In session-cookie deployments, the response also expires the refresh cookie. Never execute against a real account to verify an example. |

The JSON format is currently version 1. It can include flights, road trips and
recorded tracks, visits, collections, attraction confirmations, Want episodes,
counting preferences, copied travel plans (`travelPlans`), Motion projects with every revision (no video) and import/audit provenance. The ZIP contains `manifest.json`,
`archive.json` and `gpx/trip-<id>.gpx` for trips with stored track points.
To validate a ZIP export through HTTP, extract and submit only `archive.json`.
Validation reports may include `schemaVersion`, `summary`, and structured
`errors` or `warnings` with `code`, `path`, and `message`. A successful
validation is not a restore or proof of authenticity.

Implementation and regression references: [controller](../../backend/src/main/kotlin/io/tripventory/archive/api/PersonalArchiveController.kt),
[wire models](../../shared/src/commonMain/kotlin/io/tripventory/shared/api/PersonalArchiveModels.kt)
and [archive/erasure integration test](../../backend/src/test/kotlin/io/tripventory/archive/AccountArchiveAndErasureIntegrationTest.kt).

## Private notes, list entries and future-self capsules (TV-712)

All routes below are relative to `/api/v1/account/memories`. The current session
selects the owner. Successful responses use `Cache-Control: no-store`. No
sharing, scoring, visit creation or notifications occur.

| Request | Behaviour |
|---|---|
| `GET` | Returns `userId` and `entries` in ID order, excluding deleted entries. |
| `GET /{id}` | Returns one entry. Missing, deleted and foreign entries return 404. |
| `PUT /{id}` | Create with a fresh client UUID and `expectedVersion` 0. Replace an unlocked entry with its current version. Returns the resulting entry. |
| `DELETE /{id}?expectedVersion=1` | Explicitly discard even a sealed entry. Returns 204. The payload and schedule are cleared immediately. An owner-scoped tombstone prevents resurrection by delayed creates. |

Example request for a list entry with month precision and a future release:

```json
{
  "expectedVersion": 0,
  "content": {
    "text": "SYNTH sample",
    "listName": "SYNTH list",
    "precision": "MONTH",
    "startsOn": "2024-02"
  },
  "unlockOn": "2035-03-26",
  "unlockZone": "Europe/Warsaw"
}
```

Omit `listName` for a standalone note. Text and any list name must be nonblank,
at most 16,384 and 120 UTF-16 code units respectively. Omit both date fields
for `UNKNOWN` (the default). `YEAR`, `MONTH` and `EXACT_DAY` take only `startsOn`
as YYYY, YYYY-MM or YYYY-MM-DD. `DATE_RANGE` takes ordered inclusive ISO days
in `startsOn` and `endsOn`.

Omit both unlock fields for immediate availability. A new schedule requires a
future ISO day and an IANA zone. The server fixes `unlockAt` at that day's first
valid instant in the saved zone, rejecting skipped days. Until then every read,
including the write response and export, returns only `id`, `version`, `locked`
and release metadata. The entire `content` is null or absent. Changing device
time or zone has no effect. Refresh online to see the released content.
A replacement after release may keep the original schedule. Invalid input
returns 400. Locked edits, stale versions and repeated creates return 409.
After a lost response, read the same ID before retrying. Never mint a new ID
for a retry.

Version 1 JSON and ZIP include active entries in `privateMemories` and their
count in `account.counts.privateMemories` (both omitted when empty). Re-export
after release to include sealed text. Account erasure removes all rows including
tombstones. User-saved export files remain outside the service.

TV-713 can use the shared `PrivateMemorySession` for same-session offline reads.
Keep it on the UI dispatcher, clear before a mutation and on sign-out, account
switch or erasure, then refresh with the authenticated list. Writes and unlocks
require the server. No note payload goes to persistent device storage or the
general offline queue.
