# Tripventory local launcher (macOS)

The optional launcher preserves the existing interactive setup: OpenCode Go/GLM for text-only LOW/MED, explicit Google transport (Ultra or Gemini API)/Neon XHigh for HIGH, and one non-iCloud worktree per invocation. It does not configure credentials, install Codex, run Docker, select another ticket for a resume, or merge a PR.

After this change is merged, install the small bootstrap once from the trusted clone:

```sh
(
  set -e
  cd "$HOME/GitHub/tripventory"
  git fetch origin main
  mkdir -p "$HOME/.local/bin"
  umask 077
  launcher=$(mktemp "$HOME/.local/bin/.tripventory-next.XXXXXXXX")
  trap 'rm -f -- "$launcher"' EXIT
  GIT_NO_REPLACE_OBJECTS=1 GIT_NO_LAZY_FETCH=1 \
    git cat-file blob refs/remotes/origin/main:scripts/tripventory-bootstrap.sh > "$launcher"
  sh -n "$launcher"
  chmod 700 "$launcher"
  mv -f "$launcher" "$HOME/.local/bin/tripventory-next"
)
```

Your existing `tripventory` shell function can still call `~/.local/bin/tripventory-next`. The bootstrap verifies the clone's origin, pins its **local** `refs/remotes/origin/main` commit once per invocation, and runs that revision of `scripts/next-local.zsh`. It never executes a script from the checked-out task, fetches before choosing a runner, or falls back to another revision. Use the reviewed main branch to update the runner; this is a local trust boundary, not signature verification. The canonical runner still performs its existing fetch when it prepares a new worktree.

`/ci` loads its helpers from the same commit as the runner. If the normal fetch for `next` or `/check` brings down a different runner, the current invocation stops before selecting or claiming a task. Run the same command once more to use the new runner; unrelated changes on main don't require another invocation.

## Built-in help

Use `tripventory help`, `tripventory --help` or `help` at the interactive prompt for the Polish quick start. `tripventory help public` and `tripventory public --help` show the same topic without starting a machine. Try `help next` to distinguish a development worktree from a saved Codespace release. The help text comes from the pinned local runner revision.

## On-demand owner demo

After installing the bootstrap above, refresh the local runner with `git -C "$HOME/GitHub/tripventory" fetch origin main`. Use the existing `tripventory` function or substitute `~/.local/bin/tripventory-next` for it.

```sh
tripventory start
tripventory status
tripventory update
tripventory stop
```

At the interactive prompt type `resume` to skip Actions and reuse the installed build. `/resume med <worktree>` still resumes development. No demo command runs a model, claims a ticket or starts Gradle. Normal tiers never deploy.

From a trusted checkout, `scripts/run-local-demo.sh --codespace [action]` uses the same pinned owner launcher. Without this first flag the script still runs the local synthetic demo. The Codespace runs a CI build from main regardless of the checked-out branch. Use a prepared owner Codespace and keep exports, backups and keys outside Git. Only use `public --full` if anyone may read, edit and delete the separate copy and spend API quota. This preference persists on that Mac until `unshare`. The 30-minute app inactivity monitor needs an awake, connected Mac. See [owner setup and recovery](../../scripts/codespaces-owner/README.md).

## Development routing

Run `tripventory next med` from the shell or type `next med` at the Tripventory prompt. Choose low, med or high. Existing slash-prefixed shortcuts remain compatible.

Routing defaults and claim policy live in the repo. OpenCode Go profile/credentials and ChatGPT sign-in stay in your local Codex setup, and `TRIPVENTORY_CODEX_BIN` and `TRIPVENTORY_JAVA_HOME` may point to alternate local installs. Do not copy a home config or API key into the repo.

- `tripventory next low|med|high`: fetch main, create a local linked worktree, select exactly one ticket and save its bounded packet and model/effort. Before starting a model, the launcher probes the actual Codex sandbox with the configured permissions, then performs the existing canonical claim under its local claim lock. Immediately before starting the model it verifies the exact claim, remote HEAD and draft state again; a Ready or changed claim stops without inference. No eligible ticket, failure, or collision starts a replacement. The agent validates scope before editing, reports blockers on the existing draft and never claims again. One session lock prevents concurrent local sessions on the same worktree. Push explicitly to the existing draft branch without setting upstream.
- A terminal with `TERM=dumb` or no `TERM` uses `codex exec` (or `codex exec resume --last`) instead of the interactive TUI. The route, effort, approval policy, session permissions and claim checks stay identical. Only the pinned prompt is supplied; caller stdin is not appended. Normal Terminal sessions remain interactive. The visual OpenCode route already runs non-interactively.
- **No approvals.** The launcher always uses `--ask-for-approval never`. It passes a session-local named permission profile derived from `:workspace` with write access to this worktree's actual Git directory and the repository's shared objects, refs and logs (not the whole repository, other worktree metadata, Git config or hooks). Network is enabled for Git/GitHub and the task's tools. Shared refs/objects remain shared Git state; this is not per-branch isolation. The existing claim lock, canonical remote claim checks and explicit branch/refspec rules remain authoritative. There is no global Codex config change, broad HOME write access, or full-access fallback. The probe must succeed before a claim or model starts; if Codex or a managed policy rejects it, stop and report rather than requesting approval.
- For GLM Low/Med, public HTTPS links already supplied by the ticket, repository, CI or owner remain usable. Tasks requiring `web`, `web-research` or `vision` (including inherited profile needs) are never offered to GLM, even if those capabilities are declared. Known-link fetching for ordinary code does not make GLM a research route. An essential blocked link is a blocker, not a reason to bypass policy or guess.
- Fresh LOW GLM uses Medium reasoning; MED GLM uses High. LOW visual uses Helium Medium; MED uses Helium Medium for bounded UI-lite (higher if the ticket explicitly requires it), Neon for complex UI, and Neon XHigh for open security; ticket overrides and profile effort floors are respected. HIGH requires Neon XHigh and an explicitly enabled Google transport; no fallback. Exa opt-in is separate from known-URL/visual work; Helium handles bounded LOW/MED research, Neon High handles MED ratings and Neon XHigh handles HIGH research. A Low task requiring High is skipped rather than downgraded. Resume preserves the recorded model, effort and route; retired Carbon sessions stop without silently switching. See MODEL_GUIDE.md.
- The launcher records its real client, routed model, selected tier and reasoning effort when creating the claim. The public `session_id` is a new claim correlation ID, never a provider session ID, private URL or credential. Keep the claim metadata from the canonical writer in the final PR body and ticket status. New public claim blocks record the normalized actual model ID; the same ID drives the claim gate. Keep the original claim commit and its initial status unchanged. Legacy `withheld` claims remain unchanged; existing one-way redaction compatibility is retained.
- `tripventory /ci <pr> <full-pushed-sha>`: read the current CI verdict once, with bounded diagnostics if red. No Codex process, no retry, no merge. An unavailable hosted runner is infrastructure, not a test failure. Refresh the trusted clone's `origin/main` to use a newer runner; no reinstall is needed.
- `tripventory /wait <pr> <full-pushed-sha>`: quiet bounded CI-only wait (one hour), from the same trusted script revision as `/ci`, without starting a model or retrying jobs. Use it when the model shell cannot block for the full interval. It does not substitute for applicable screenshot review.
- `tripventory /resume low|med|high <worktree>`: retains the recorded model, effort and capability route, checks the existing branch/PR, does not reselect and never retries a consumed claim. An older clean detached worktree with an intact pinned packet/runtime and no claim-attempt marker can finish its one claim and start a fresh conversation, so stale approval/claim instructions cannot return. An already claimed worktree resumes the last session scoped to that worktree, using current instructions and the same permissions profile; it does not pass `--add-dir` (Codex 0.179 resume regression). Pre-migration worktrees without a pinned packet can resume a verified existing PR only. CI-only resume refuses worktrees without the current verification guards before starting Codex; preserve uncommitted changes and integrate reviewed `origin/main` according to the branch-update policy (no rebase or force-push), then resume. Alternatively explicitly use `TRIPVENTORY_VERIFY_MODE=local tripventory /resume med|high <worktree>` if local builds are acceptable. The launcher otherwise leaves the worktree intact. On a claimed resume it refuses an independently advanced remote HEAD or a Ready PR before starting the model. It leaves Ready, the branch and any unpublished work unchanged, prints model-free /ci and /wait commands for the verified PR and SHA, and never changes Ready back to draft. Only the owner may personally restore draft and coordinate existing write ownership. On an owned draft it prepares an uncommitted merge outside the sandbox only for the existing bounded conflict-recovery conditions, and rechecks the same PR, remote HEAD, draft state and local HEAD immediately before model startup. It stages the canonical `.agents`, `.codex` and trusted `.opencode` bytes, leaves ordinary conflicts for the same owner to resolve, and never pushes, rebases, widens permissions, or auto-resolves conflicts. On a claimed resume, CI-only and exact Google configuration guards are checked after this bounded recovery, before model startup; an incompatible pinned configuration still stops. Dirty checkouts and protected-path conflicts require operator coordination. The owner may explicitly switch only the Google transport using the local `gemini-api.enabled` marker described in [MODEL_GUIDE](MODEL_GUIDE.md); this is metered API usage and keeps the original claim. Neither authentication nor a model catalogue result proves available paid quota.


The Mac launcher defaults to `ci-only`. `tripventory next low|med|high` keep Git/merge checks, script and data validation, and PR-body validation local. The draft's exact-merge CI runs selected JVM/backend/PostGIS, Wasm/Chromium, performance, native, and screenshot jobs; Ready-only gates remain unchanged. Green lightweight preflight only permits pushing a draft, not marking it Ready. The `check.sh` and `run-web-e2e.sh` entrypoints refuse CI-only execution; this is a workflow guard, not a sandbox against arbitrary direct tool invocations. `tripventory /check` shows the mode. To opt in to local Gradle for one session, set `TRIPVENTORY_VERIFY_MODE=local` when calling the launcher. After each push, Mac agents use the one bounded, quiet exact-HEAD waiter in the [next skill](../../.agents/skills/next/SKILL.md#local-visual-completion), not repeated model calls or an immediate PENDING handoff. The local process sleeps/polls without model tokens; V0 waits only for CI, while a vision-capable V1–V3 session adds `--wait-screenshots` and inspects the actual current originals. GLM never downloads or reviews images. The operator's `/ci <pr> <head>` stays a one-shot diagnostic. For UI, preserve independent review of the affected originals and interactions; unchanged evidence can only be reused by the same reviewer under the existing receipt rules.

## Shared entry point (Linux/cloud and Mac)

From a trusted checkout:

- `bash scripts/next-workflow.sh plan med` selects once and prints the same bounded packet as the Mac launcher. It needs GitHub read access and the canonical Tripventory `origin` for current PR and branch-only claim checks. `plan --ticket TV-123` prepares a named packet only; it does not select or reserve work.
- `bash scripts/next-workflow.sh ci 123 <full-pushed-sha>` is a manual snapshot only. For /next completion use the [bounded wait](../../.agents/skills/next/SKILL.md#local-visual-completion). The snapshot checks the exact head once, with bounded diagnosis only when red. It needs GitHub read access; it does not run tests, a model or a retry. The Mac `/ci` exports the helper scripts from its reviewed `origin/main` rather than running a dirty checkout.
- Platform launch, model credentials and session resume remain local. Claim and publication still use the existing authorised workflow; no credential transfer or second claim path is introduced.


When adding a new highest backlog ticket, run `bash scripts/check-digest.sh --context-only` for a quick check that the epic index mentions it. This editor check does not replace full preflight or CI.
