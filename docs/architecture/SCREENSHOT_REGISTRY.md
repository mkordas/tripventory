# PR screenshot registry

Each group owns a JSON manifest in `scripts/screenshot-views/<group>.json`. A PR can add a new group and its matching Kotlin smoke scenario without modifying the controller or any other group. Example:

```json
{
  "checkpoints": [["flight-import-wide", "desktop"], ["flight-import-phone", "mobile"]],
  "paths": ["composeApp/src/**/FlightImport*.kt", "e2eTest/src/**/FlightImportWebE2ETest.kt"]
}
```

Paths are case-insensitive repository-relative globs; only Compose and E2E paths are allowed. A changed manifest also selects its own checkpoints in auto mode. Existing screens keep their ordered path rules in the manifest's optional `rules` array (priority, order, patterns); the smallest matching priority wins and ties select all groups in declared order. Explicit paths are additive, not a replacement for priority coverage. Old literal registries use the trusted local manifest rules as fallback. Declare exact, globally unique checkpoint IDs in `captureEvidence` or `captureResponsiveEvidence` calls. Explicit requests such as `/screenshots flight-import mobile` work against the tested merge, even before the manifest lands on main.

The trusted controller reads bounded JSON from the exact tested commit, validates it as data, and never executes the PR's controller code in the manual request or publish path. Old branches with a literal Python VIEWS table remain supported.

## Bounded retry

When the default branch advances during rendering, the publisher rejects the obsolete evidence and dispatches one fresh manual workflow for the unchanged PR head and screenshot selector. The retry resolves the current merge and runs the selected scenarios from scratch (an exact-revision build bundle may be reused). Failed renders never publish partial evidence. A second obsolete attempt stops without dispatching another run. A changed selector, head, closed PR, or unchanged base does not trigger a retry. The dispatch workflow is available once this infrastructure is merged to the default branch.

Disabled evidence and non-UI automatic plans skip remote manifest reads. A deleted manifest is marked as unmapped rather than silently approved. The retry dispatcher checks that the default branch already supports its input contract before attempting a dispatch.

Publishers use a private temporary cache for immutable registry declarations, rechecking live PR state on every validation. Retry dispatches are deduplicated by PR, head, destination base and selector under the shared per-PR write lock. Existing pending/published targets are not overwritten by duplicate retries. Normal CI checks out the publisher from the default branch and skips evidence during the protocol rollout rather than executing the PR's publisher with write permissions.

Retry targets are reserved before dispatch to avoid duplicates even after an ambiguous API response; a failed reservation/dispatch is recoverable with an explicit `/screenshots`. Existing evidence must also match the exact tested merge revision, not just HEAD/BASE.
