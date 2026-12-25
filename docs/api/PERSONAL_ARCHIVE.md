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
counting preferences, Motion projects with every revision (no video) and import/audit provenance. The ZIP contains `manifest.json`,
`archive.json` and `gpx/trip-<id>.gpx` for trips with stored track points.
To validate a ZIP export through HTTP, extract and submit only `archive.json`.
Validation reports may include `schemaVersion`, `summary`, and structured
`errors` or `warnings` with `code`, `path`, and `message`. A successful
validation is not a restore or proof of authenticity.

Implementation and regression references: [controller](../../backend/src/main/kotlin/io/tripventory/archive/api/PersonalArchiveController.kt),
[wire models](../../shared/src/commonMain/kotlin/io/tripventory/shared/api/PersonalArchiveModels.kt)
and [archive/erasure integration test](../../backend/src/test/kotlin/io/tripventory/archive/AccountArchiveAndErasureIntegrationTest.kt).
