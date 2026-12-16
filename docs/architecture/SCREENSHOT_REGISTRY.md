# PR screenshot registry

Each group owns a JSON manifest in `scripts/screenshot-views/<group>.json`. A PR can add a new group and its matching Kotlin smoke scenario without modifying the controller or any other group. Example:

```json
{
  "checkpoints": [["flight-import-wide", "desktop"], ["flight-import-phone", "mobile"]],
  "paths": ["composeApp/src/**/FlightImport*.kt", "e2eTest/src/**/FlightImportWebE2ETest.kt"]
}
```

Paths are case-insensitive repository-relative globs; only Compose and E2E paths are allowed. A changed manifest also selects its own checkpoints in auto mode. Existing screens keep ordered path rules in the manifest's optional `rules` array (priority, order, patterns); the smallest matching priority wins and ties select all groups in declared order. Explicit paths are additive. Old literal registries use the trusted local manifest rules as fallback. Declare globally unique checkpoint IDs in `captureEvidence` or `captureResponsiveEvidence` calls.

## Branch-native evidence (protocol 3)

Ordinary integration CI still tests GitHub's synthetic merge. It no longer selects, renders, or publishes PR screenshots. The separate default-branch workflow handles opened, reopened, synchronized PRs, selector edits, maintainer `/screenshots` commands and manual dispatch. Only same-repository PRs targeting the default branch are supported.

1. The trusted request job resolves the open PR's exact HEAD. It reads manifests at HEAD as bounded data, never executing PR controller code. In auto mode it snapshots the current PR file list once, validates coverage and freezes the plan. Explicit requests work even for a new view on a conflicted branch.
2. The plan artifact is bound to the trusted job's SHA-256 output. The isolated renderer checks out exact HEAD, builds its production Wasm/backend, and runs the selected Chromium scenarios from HEAD. It has read-only contents access, no persisted checkout credentials and no shared Gradle cache.
3. A separate runner checks out the same trusted workflow SHA, downloads only the evidence artifact, verifies the plan digest, expected PR/HEAD and current selector, validates exact PNG names and dimensions, and publishes immutable image links. No branch code is executed with write permissions.

Advancing main or changing mergeability never invalidates a HEAD capture. A changed head, closed or retargeted PR, changed selector, tampered plan, or a newer reserved request cannot publish. A new explicit request can recalculate automatic selection against the then-current PR diff. Failed renders do not publish partial results; the pending comment links to the run. There is no base retry. Branch screenshots are evidence of HEAD only, not visual approval of the integrated merge. Normal integration CI and the independent review gate remain in place.

During rollout, older CI jobs skip the protocol-3 publisher (their protocol-2 guard); an old manual workflow cannot invoke the new publisher with merge arguments. Existing branches can request fresh evidence after this workflow reaches main. Previously running protocol-2 publishers already executing old code may finish; refresh if needed. The first implementation builds the branch bundle in its own job, rather than reusing a synthetic-merge bundle. Exact-HEAD cross-run bundle reuse is a separate optimization.

