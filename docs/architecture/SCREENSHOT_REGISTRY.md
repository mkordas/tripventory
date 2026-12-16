# PR screenshot registry

Each group owns a JSON manifest in `scripts/screenshot-views/<group>.json`. A PR can add a new group and its matching Kotlin smoke scenario without modifying the controller or any other group. Example:

```json
{
  "checkpoints": [["flight-import-wide", "desktop"], ["flight-import-phone", "mobile"]],
  "paths": ["composeApp/src/**/FlightImport*.kt", "e2eTest/src/**/FlightImportWebE2ETest.kt"]
}
```

Paths are case-insensitive repository-relative globs; only Compose and E2E paths are allowed. A changed manifest also selects its own checkpoints in auto mode. Existing screens keep ordered path rules in the manifest's optional `rules` array (priority, order, patterns); the smallest matching priority wins and ties select all groups in declared order. Explicit paths are additive. Old literal registries use the trusted local manifest rules as fallback. Declare globally unique checkpoint IDs in `captureEvidence` or `captureResponsiveEvidence` calls.

## Hybrid evidence: merge-preferred, HEAD-guaranteed (protocol 3)

Ordinary integration CI still tests GitHub's synthetic merge. It no longer selects, renders, or publishes PR screenshots. The separate default-branch workflow handles opened, reopened, synchronized PRs, selector edits, maintainer `/screenshots` commands and manual dispatch. Only same-repository PRs targeting the default branch are supported.

1. The trusted request job resolves the open PR's exact HEAD. It reads manifests at HEAD as bounded data, never executing PR controller code. In auto mode it snapshots the current PR file list once, validates coverage and freezes the plan. Explicit requests work even for a new view on a conflicted branch.
2. The trusted request may reserve a synthetic merge candidate only if GitHub already reports a clean merge, its immutable parents match the current base and HEAD, and a same-PR CI run already exposes all three bundle artifacts. One optional metadata probe (eight-second budget), no polling or branch modification. A missing, stale or unavailable candidate is an ordinary HEAD path. The selection always comes from HEAD.
3. The plan artifact is bound to the trusted job's SHA-256 output. The optional merge renderer verifies the reserved CI run's exact revision manifest and production marker (90-second download budget), checks out the exact synthetic merge, verifies its parents and executes only selected Chromium scenarios. It never builds the merge bundle. If the optional attempt fails, including checkout, cache, scenarios, or artifact validation, a fresh isolated runner builds and renders HEAD instead. A superseded request skips before expensive work. No simultaneous speculative builds; no waiting for integration CI.
4. A separate runner checks out the same trusted workflow SHA, downloads only the successful source-specific evidence artifact, verifies the plan digest, expected PR/HEAD, current selector and source authorized by the plan, validates exact PNG names and dimensions, and publishes immutable image links. Both renderers are read-only, without persisted checkout credentials or shared Gradle cache. No branch code is executed with write permissions.

Advancing main or changing mergeability never invalidates a capture for an unchanged HEAD. Integrated evidence explicitly names the captured merge SHA and historical base, not the latest main. HEAD fallback is explicitly labeled. A changed head, closed or retargeted PR, changed selector, tampered plan, or a newer reserved request cannot publish. A new explicit request can recalculate automatic selection against the then-current PR diff. Failed renders do not publish partial results; the pending comment links to the run. A failed optional integrated attempt falls back once to HEAD. There is no base retry. Branch screenshots are evidence of HEAD only, not visual approval of the integrated merge. Normal integration CI and the independent review gate remain in place.

During rollout, older CI jobs skip the protocol-3 publisher (their protocol-2 guard); an old manual workflow cannot invoke the new publisher with merge arguments. Existing branches can request fresh evidence after this workflow reaches main. Previously running protocol-2 publishers already executing old code may finish; refresh if needed. HEAD cross-run bundle reuse is a separate optimization. Automatic initial requests often take the HEAD path because CI has not yet finished building; explicit refreshes can exploit retained merge artifacts. A failed optional attempt incurs bounded probe/download time and potentially a smoke attempt, but cannot block HEAD fallback.

