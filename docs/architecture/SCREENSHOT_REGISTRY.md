# PR screenshot registry

Each group owns a JSON manifest in `scripts/screenshot-views/<group>.json`. A PR can add a new group and its matching Kotlin smoke scenario without modifying the controller or any other group. Example:

```json
{
  "checkpoints": [["flight-import-wide", "desktop"], ["flight-import-phone", "mobile"]],
  "paths": ["composeApp/src/**/FlightImport*.kt", "e2eTest/src/**/FlightImportWebE2ETest.kt"]
}
```

Paths are case-insensitive repository-relative globs; only Compose and E2E paths are allowed. A changed manifest also selects its own checkpoints in auto mode. Existing screens keep ordered path rules in the manifest's optional `rules` array (priority, order, patterns); the smallest matching priority wins and ties select all groups in declared order. Explicit paths are additive. Old literal registries use the trusted local manifest rules as fallback. Declare globally unique checkpoint IDs in `captureEvidence` or `captureResponsiveEvidence` calls.

The `mobile` (390×844) and `mobile-compact` (360×800) checkpoint labels specify exact PNG dimensions, not input capability. Use `mobile-compact` only for a named, intentionally captured 360×800 view. Resizing an existing browser context does not turn on touchscreen support. For a responsive before/after capture in the same context, use its existing real pointer input and call the result viewport evidence. To verify a tap or long press, use a touch-enabled context (`@Tag("touch")` in the Web fixture; add `@Tag("mobile")` for the phone profile) and assert the resulting state separately. Do not retry a touch failure as a click and call it a touch pass.

### Adding a view without breaking the image budget

A request can select at most 12 images. Explicit selections over the limit fail; auto selection can return the first 12 with an incomplete-coverage warning. Before adding to an existing group, validate the complete explicit `Screenshots:` request (not just the new checkpoint) from the proposed checkout:

```bash
python3 scripts/pr-screenshots.py field --body /path/to/pr-body.md
python3 -m unittest discover -s scripts/tests -p test_pr_screenshots.py
```

The local `field` command has no changed-path list, so it cannot validate an `auto` selection's count or coverage. For `auto`, check the PR's published view manifest and its coverage warning for the exact revision.

If a standard combination already uses all 12 slots, keep its existing coverage and put the new state in a separate group without path rules. Request the exact checkpoint together with only the other views needed for that review. The new manifest still participates in auto selection while it is being introduced; use an explicit request if that combined automatic selection would exceed the budget.

## CI throughput and screenshot runner capacity

The optional repository variable `TRIPVENTORY_SCREENSHOT_HOSTED_RUNNER` may name a dedicated **GitHub-managed Linux** runner label (Ubuntu 24.04-compatible, Docker, JDK setup and browser dependencies). Leave it unset for standard `ubuntu-24.04`. All screenshot jobs use that pool, including trusted publication; normal integration CI stays on its existing pool. Do not assign a persistent self-hosted runner to this public repository's PR renderer. Capacity must be provisioned and authorized separately; a variable alone does not reserve capacity. Validate the pool with a same-repo draft UI PR before rollout. Compare queue wait (job `created_at` to runner `started_at`) and commit-to-publication against the previous configuration, keeping exact revision, visual coverage, and required CI gates unchanged.

Use the read-only queue report for a concrete workflow run (no CI job is added):

```bash
gh api --paginate --slurp repos/mkordas/tripventory/actions/runs/RUN_ID/jobs | python3 scripts/ci-queue-report.py
```

Compare several representative UI PRs at similar load, with a target p95 queue wait below 60 seconds and commit-to-publication below ten minutes. Keep the existing required test names and nightly full cross-browser runs; the PR smoke matrix combines flights and wrapped into one two-worker `journeys` job, preserves the single-worker explore job, and combines places with the catch-all in a two-worker `discovery` job. The five-shard diagnostic selectors remain available. On the exact five-shard #841 run 51178052090, summed E2E case timings were 272s flights, 269s wrapped, 179s places and 435s catalogue; the new partition is about 541s / 614s of case work rather than 720s / 435s. These are not elapsed times or a new-run benchmark. Verify all class groups run exactly once and compare elapsed time, memory, and failures before marking the optimization ready. If combined memory or latency regresses, restore the five-shard matrix without changing coverage. Request GitHub Support capacity separately if the queue remains saturated; no workflow change increases the account's concurrency limit.

## Hybrid evidence: merge-preferred, HEAD-guaranteed (protocol 3)

Ordinary integration CI still tests GitHub's synthetic merge. It no longer selects, renders, or publishes PR screenshots. The separate default-branch workflow handles opened, reopened, synchronized PRs, selector edits, maintainer `/screenshots` commands and manual dispatch. Only same-repository PRs targeting the default branch are supported.

1. The trusted request job performs admission and reservation on one runner, resolves the open PR's exact live HEAD and selector. Eligible automatic events share a per-PR latest-only pending workflow group; a running workflow (possibly publishing) is never canceled by this group. Manual requests use unique workflow groups. Because body edits or out-of-order callbacks may replace a queued synchronize event, the trusted controller reconciles live state rather than treating an old event payload as authoritative. This caps new automatic backlog at one active and one pending per PR; the latest pending may wait for the active workflow to leave its group. Automatic duplicates for an identical HEAD/selection retain current published evidence or an active reservation; explicit refresh and terminal failures remain retryable. An unrelated PR body edit cannot repeat an identical failed selection; a changed selector or head, reopen or explicit refresh still retries. The write lock protects request/publication from overlapping mutations. Once the replacement plan artifact is retained, the request may cancel its prior active automatic screenshot run only after checking the trusted reservation ID, same repository/workflow/event, and same PR in the immutable prior plan artifact (never normal CI, manual requests, the current run, or missing/invalid evidence). Empty capture plans go straight to validated publication without reserving a renderer. It reads manifests at HEAD as bounded data, never executing PR controller code. In auto mode it selects from an immutable base-SHA...HEAD comparison (bare blobless Git fallback for the API's 300-file cap), validates coverage and freezes the plan. Later base changes cannot invalidate it. Explicit requests work even for a new view on a conflicted branch.
2. The trusted request may reserve a synthetic merge candidate only if GitHub already reports a clean merge, its immutable ordered parents match the live base ref and HEAD, and a same-repository, same-PR pull-request CI run for that HEAD already exposes all three bundle artifacts. The metadata base SHA in PR and run payloads can be stale; neither is authoritative over the live ref and immutable parents. The exact attempt must have one completed successful bundle producer. All three live nonempty artifact IDs must be unique and have creation timestamps within that producer’s lifetime. The plan pins the run ID, attempt, producer ID and all three artifact IDs. One optional metadata probe (eight-second budget), no polling or branch modification. A missing, stale or unavailable candidate is an ordinary HEAD path. The selection always comes from HEAD.
3. The plan artifact is bound to the trusted job's SHA-256 output. The optional merge renderer verifies the reserved CI run, attempt, successful producer and immutable artifact IDs before and after downloads, exact revision manifest and production marker (90-second download budget), checks out the exact synthetic merge, verifies its parents and executes only selected Chromium scenarios. It never builds the merge bundle. The optional job has a five-minute runner budget and a three-minute capture-step budget; it disables the E2E retry even on older revisions. If it fails, including checkout, cache, scenarios, timeout or artifact validation, a fresh isolated runner restores an exact HEAD production bundle or builds HEAD. A 60-second optional HEAD cache probe uses retained per-SHA artifacts, independent of the view selector; a cache miss builds normally. The trusted read-only watchdog checks the current reservation every 15 seconds during Gradle/capture and terminates only its own obsolete process group; it never cancels a newer request or publisher. No simultaneous speculative builds; no waiting for integration CI. For a cache miss the renderer still builds HEAD. For example, PR #928 run 51728407633 rebuilt for 13m14s while the matching CI bundle in 51728410100 was available about 5m34s before that build ended. Event-driven reuse of an in-progress CI bundle remains separate work: it needs a trusted, supersession-aware reservation continuation and must not occupy a runner waiting for CI or reuse a bundle from an unverified revision. The renderer can restore exact pinned Gradle/Chromium distribution caches from the default-branch namespace; it never saves shared caches, and the Gradle home cache remains disabled.
4. A separate runner checks out the same trusted workflow SHA, downloads only the successful source-specific evidence artifact, verifies the plan digest, expected PR/HEAD, current selector and source authorized by the plan, validates exact PNG names and dimensions, and publishes immutable image links. Both renderers are read-only, without persisted checkout credentials or shared Gradle cache. No branch code is executed with write permissions.

Advancing main or changing mergeability never invalidates a capture for an unchanged HEAD. Integrated evidence explicitly names the captured merge SHA and historical base, not the latest main. HEAD fallback is explicitly labeled. A changed head, closed or retargeted PR, changed selector, tampered plan, or a newer reserved request cannot publish. A new explicit request can recalculate automatic selection against the then-current PR diff. Failed renders do not publish partial results. The trusted terminal failure job updates the current reservation to Failed if neither renderer delivers evidence or publication fails; stale or superseded requests cannot write status. The request job also reports a plan-artifact upload failure using its still-local trusted plan under the same lock. Refreshes of the same immutable HEAD and visual selection retain previously published image links, even if the optional merge bundle changes, and identify the original source revision and previous evidence separately from the latest request status. Successful publication replaces the refresh status. Planning and render job summaries expose image count, duration and outcome. A failed optional integrated attempt falls back once to HEAD. There is no base retry. Branch screenshots are evidence of HEAD only, not visual approval of the integrated merge. Normal integration CI and the independent review gate remain in place.

During rollout, older CI jobs skip the protocol-3 publisher (their protocol-2 guard); an old manual workflow cannot invoke the new publisher with merge arguments. Existing branches can request fresh evidence after this workflow reaches main. Previously running protocol-2 publishers already executing old code may finish; refresh if needed. Automatic initial requests often take the HEAD path because CI has not yet finished building; explicit refreshes can exploit retained merge or HEAD artifacts. HEAD bundles expire after three days and use a versioned per-SHA artifact name, never a shared Gradle cache. A failed optional attempt incurs bounded probe/download time and potentially a smoke attempt, but cannot block HEAD fallback.


## Reviewer quick path

**V0: skip. V1–V3: CI captures, reviewers consume.** Check vision capability first. No vision: delegate visual review per [AGENTS.md Independent review](../../AGENTS.md#independent-review) without downloading; finish other work. One primary retrieval attempt + one supported fallback per unchanged evidence set. Never manually poll, rebuild, search other runs or logs, or put Base64 in model text to recover CI evidence. Mac vision sessions use the [bounded wait in the next skill](../../.agents/skills/next/SKILL.md#local-visual-completion) before retrieving current originals; waiting for an existing workflow is not another render or recovery attempt.

| Need | Action |
|---|---|
| Full visual review (CLI + vision) | `scripts/screenshots.sh PR` |
| Specific changed view | Add `--view ID` (repeatable) |
| Publication status only | `--status` |
| Current selection / hashes | `--list` or `--json` (metadata only) |
| Find checkpoint IDs offline | `scripts/screenshots.sh --registry FILTER` (use PR checkout for new groups) |
| Revisit known evidence comment | Add `--comment-id ID` (otherwise scan up to 3 pages, then use locator if needed) |
| Browser + vision | Inspect the single bot UI evidence comment |
| API + vision | Use the direct comment recipe below |

Python 3 + authenticated gh required for CLI network access. No installs/builds/retries for retrieval. Use originals for final review; optional `--preview` (≤960px edge) or `--contact-sheet` (≤12 labeled thumbnails) require already-installed Pillow and are triage aids, not substitutes for readable evidence. Only requested variant paths are returned; originals stay cached. Motion still requires appropriate motion evidence.

### API-only direct comment recipe

All calls are GETs on GitHub (authenticated if required). Prefer a known comment ID from prior handoff; otherwise use the small locator at `contents/PR-{pr}/review.json?ref=pr-evidence` under `/repos/{owner}/{repo}/` (raw JSON or decode its Contents API envelope **inside the tool**). It contains only `schema: 1, pr, comment_id`. Then fetch `pulls/{pr}` (current head/body) and `issues/comments/{comment_id}` directly. Confirm the comment belongs to that PR (`issue_url`), is from `github-actions[bot]` and starts with `<!-- pr-evidence -->`. Use the latest status + manifest below; the mutable locator itself is never evidence. If unavailable (including legacy/unpublished PRs), one bounded fallback: fetch issue comments (at most three pages of 100), filter to the bot marker **inside the tool**, and return only that comment/manifest. Do not feed the entire discussion to the model. Browser direct-view fallback for legacy comments only if supported. Stop when the available tool cannot perform these operations or display images. No automatic refresh for access problems.

After validating current HEAD/selector/status, fetch only relevant PNGs at the immutable ref using the repository Contents API raw media type (or decode in a tool and pass binary directly to vision). Never return encoded bytes as model text. On cold retrieval recheck current PR/comment identity before treating images as current; recheck before approval as usual. Preserve the comment ID, revision, selection and inspected hashes in the handoff so later reviewers can avoid unnecessary downloads and image ingestion.

### Known-run HEAD triage before publication

If publication is pending but the current bot reservation or trusted handoff already gives the exact render run, inspect its artifact metadata once. Request **`pr-ui-evidence-head`**, not **`screenshot-head-v1-<PR>-<HEAD>`** (the latter is the production build bundle, not rendered screenshots). Read only `plan.json` and the requested PNG member(s) from that one evidence ZIP; do not extract the archive to a workspace or load other images into context.

For triage, require the plan's PR number and `head` to match the live PR; `revision` must equal that same HEAD. Check the current screenshot selector, that the requested ID is in `views`, and that its PNG matches the specified viewport. If any check fails or the named artifact is missing or expired, stop. Do not retry, scan older runs, or substitute a merge artifact. Label the result **unpublished HEAD triage**; this does not change `PUBLICATION`, record a review receipt, or satisfy any Ready/merge/visual gate. Final review still uses the trusted publication path above.

### When a selected card is still loading

Treat selection and the resulting detail as separate states. A successful search response and a click on its result do not establish that the detail data has arrived. In Chromium, arm `page.waitForResponse` for the exact detail GET before the real click, assert a successful response, then verify the visible title and target state before capturing. For an airport profile this is `/api/v1/airports/<lookup identifier>`, not the directory search. Use the existing test fixture or real local backend; do not add a sleep or substitute a different airport. On failure, a selected profile shell with its loading message means the click landed: diagnose the request/state before changing the locator. (#509, #486.)

### Recover a failed publication without rendering again

If `render-head / render` succeeded and `publish` failed before publishing (for example during checkout), reuse the existing render. Confirm the open PR's exact HEAD, current screenshot reservation/run, and unchanged selector. Check the original render artifact is available and the bot comment has not already been published for this request. A maintainer can then rerun the **single failed `publish` job** once, not the workflow, render jobs, or application tests. Inspect the new publish attempt and the bot comment afterwards. Do not retry a stale/superseded request or interpret a missing image link as a failed render. If publication still fails, report it as pending; unpublished images remain triage only.

### Re-review without reopening unchanged screenshots

After actually inspecting an original, keep its `key` and per-view SHA from the CLI output. Use a private, stable identifier for your review session; a separate review pass or reviewer uses a different identifier and opens the needed originals. Use a local path outside the repo:

```bash
receipt="$(mktemp -d)/review.json"
scripts/screenshots.sh 123 --record-review "$receipt" --reviewer review-a \
  --evidence-key <key> --inspected <view-id>=<sha256>
scripts/screenshots.sh 123 --since-review "$receipt" --reviewer review-a \
  --reuse-view <view-id>
```

Record only originals actually inspected, not previews; repeat `--inspected` for several. Receipts are local and never uploaded. On re-review acknowledge each view whose relevant UI inputs and behavior are unchanged. The command checks current publication, PR, reviewer, selector, view coverage, source kind, viewport and exact PNG digest; it opens the other originals and reports the reused ones separately. A changed selector/source, changed bytes, another reviewer, pending publication or unknown evidence cannot reuse that receipt. Never substitute identical pixels for interaction checks, skip CI capture by comparing SHA, or mark design approved based on a receipt alone.

### Result and cache contract

CLI separates `PUBLICATION=ready|none|incomplete|pending|failed|stale|legacy|unavailable` from `ACCESS=metadata|ok|partial|triage-only|none|unavailable`. Ready means published, not design approval. Incomplete/partial, stale/unverified, unavailable or missing required review remains pending. With a first download error, no further network requests are attempted; already acquired/cached paths and missing IDs are reported together. Unknown requested IDs do not block known IDs; metadata modes filter identically. Report includes comment ID, selection, key, run, source and hashes when available. Cold successful retrieval confirms HEAD/selector/reservation after downloading; changed or unverified results are triage-only. Cache-only retrieval uses the initial check; confirm current identity before approval.

During refresh, a prior publication for the same HEAD and visual selection can be exposed in metadata, preserving its original key/source/revision. `--previous` explicitly allows these retained images for triage only; the latest pending/failed request remains pending/failed and never exits successfully for visual approval. No automatic refresh/retry on missing evidence.

Eight seconds per network call; 40 seconds total network budget, including a 4–16 second adaptive reserve for the final identity check based on initial metadata latency. Typically two metadata requests (four on successful cold retrieval), plus one raw request per uncached selected view. A large discussion may need up to three pages and a single locator/direct-comment fallback. Exit 0: ready with successful requested access, or explicit none in metadata/no-image mode; 2: incomplete, unavailable, previous, or error. None is not V0 approval; use the actual diff. Metrics: metadata/image requests, downloaded bytes, cache/preview hits, elapsed, zero retries/renders. JSON mode emits a single metadata result.

Images are verified against SHA-256 and expected PNG dimensions; atomic content-addressed cache under `$XDG_CACHE_HOME/tripventory/screenshots` (default `~/.cache/tripventory/screenshots`). Individual previews cache by image hash and scale; contact sheets cache by ordered IDs/hashes. Best-effort daily TTL cleanup removes known files unused for 30 days, not unrelated files; touch on reuse. Identical images need not enter model context again if prior inspection and relevant inputs still match. No cross-HEAD render exemption: a future render fingerprint must cover all transitive UI, backend, fixture, asset, dependency and toolchain inputs before changing capture policy.

### Compact manifest (schema 1)

The trusted publisher appends a hidden one-line JSON marker to the authoritative PR comment: `<!-- pr-screenshot-manifest: {...} -->`. Fields: `schema, pr, head, spec, key, selection, source, revision, commit, unmapped, views`. Each view has `id, viewport, sha256`; mobile 390×844, mobile-compact 360×800, desktop 1440×1000, mobile-3x 1170×2532. The exact immutable path is `PR-{pr}/{head}/{key}/{id}.png` at ref `commit`. `unmapped` counts unmapped paths; the plan/comment retains coverage details. For explicit no-image publication commit is null, views empty. Existing V0 requests may have no comment/locator. Current HEAD, selector, reservation markers, source revision and latest status must match. Retained previous evidence uses its original published key and same selection; it is not the latest reservation. No new hosting, build, image duplication or model call.
