# PR screenshot registry

Each group owns a JSON manifest in `scripts/screenshot-views/<group>.json`. A PR can add a new group and its matching Kotlin smoke scenario without modifying the controller or any other group. Example:

```json
{
  "checkpoints": [["flight-import-wide", "desktop"], ["flight-import-phone", "mobile"]],
  "paths": ["composeApp/src/**/FlightImport*.kt", "e2eTest/src/**/FlightImportWebE2ETest.kt"]
}
```

Paths are case-insensitive repository-relative globs; only Compose and E2E paths are allowed. A changed manifest also selects its own checkpoints in auto mode. Existing legacy path rules remain as fallback. Declare exact, globally unique checkpoint IDs in `captureEvidence` or `captureResponsiveEvidence` calls. Explicit requests such as `/screenshots flight-import mobile` work against the tested merge, even before the manifest lands on main.

The trusted controller reads bounded JSON from the exact tested commit, validates it as data, and never executes the PR's controller code in the manual request or publish path. Old branches with a literal Python VIEWS table remain supported.
