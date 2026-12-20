# Tripventory local launcher (macOS)

The optional launcher preserves the existing interactive setup: OpenCode Go/GLM for LOW/MED, ChatGPT sign-in for HIGH, and one non-iCloud worktree per invocation. It does not configure credentials, install Codex, run Docker, select another ticket, or merge.

After the reviewed change is on `main`, from your trusted Tripventory checkout:

```sh
git fetch origin main
mkdir -p "$HOME/.local/bin"
umask 077
launcher=$(mktemp "$HOME/.local/bin/.tripventory-next.XXXXXXXX") &&
  git show origin/main:scripts/next-local.zsh > "$launcher" &&
  zsh -n "$launcher" &&
  chmod 700 "$launcher" &&
  mv -f "$launcher" "$HOME/.local/bin/tripventory-next"
```

Your existing `tripventory` shell function can keep calling `~/.local/bin/tripventory-next`. The launcher expects the existing clone at `~/GitHub/tripventory` and the existing OpenCode Go and Homebrew JDK 21 setups; `TRIPVENTORY_CODEX_BIN` and `TRIPVENTORY_JAVA_HOME` may point to alternate local installs. Only update the installed launcher from a reviewed revision.

- `tripventory /next low|med|high`: fetch main, create a local linked worktree, select exactly one ticket and save its bounded packet and model/effort. Before starting a model, the launcher probes the actual Codex sandbox with the configured permissions, then performs the existing canonical claim under its local claim lock. It starts the model only after the claim and draft are verified. No eligible ticket, failure, or collision starts a replacement. The agent validates scope before editing, reports blockers on the existing draft and never claims again. One session lock prevents concurrent local sessions on the same worktree. Push explicitly to the existing draft branch without setting upstream.
- **No approvals.** The launcher always uses `--ask-for-approval never`. It passes a session-local named permission profile derived from `:workspace` with write access to this worktree's actual Git directory and the repository's shared objects, refs and logs (not the whole repository, other worktree metadata, Git config or hooks). Network is enabled for Git/GitHub and the task's tools. Shared refs/objects remain shared Git state; this is not per-branch isolation. The existing claim lock, canonical remote claim checks and explicit branch/refspec rules remain authoritative. There is no global Codex config change, broad HOME write access, or full-access fallback. The probe must succeed before a claim or model starts; if Codex or a managed policy rejects it, stop and report rather than requesting approval.
- The launcher records its real client, routed model, selected tier and reasoning effort when creating the claim. The public `session_id` is a new claim correlation ID, never a provider session ID, private URL or credential. Keep the claim metadata in the final PR body and ticket status.
- `tripventory /ci <pr> <full-pushed-sha>`: read the current CI verdict once, with bounded diagnostics if red. No Codex process, no retry, no merge. An unavailable hosted runner is infrastructure, not a test failure. Refresh `origin/main` manually when updating the installed tools.
- `tripventory /resume low|med|high <worktree>`: retains the recorded model/provider and effort, checks the existing branch/PR, does not reselect and never retries a consumed claim. An older clean detached worktree with an intact pinned packet/runtime and no claim-attempt marker can finish its one claim and start a fresh conversation, so stale approval/claim instructions cannot return. An already claimed worktree resumes the last session scoped to that worktree, using current instructions and the same permissions profile; it does not pass `--add-dir` (Codex 0.179 resume regression). Pre-migration worktrees without a pinned packet can resume a verified existing PR only. CI-only resume refuses worktrees without the current verification guards before starting Codex; preserve uncommitted changes and integrate reviewed `origin/main` according to the branch-update policy (no rebase or force-push), then resume. Alternatively explicitly use `TRIPVENTORY_VERIFY_MODE=local tripventory /resume med|high <worktree>` if local builds are acceptable. The launcher never updates the existing worktree itself.


The Mac launcher defaults to `ci-only`. `tripventory /next low|med|high` keep Git/merge checks, script and data validation, and PR-body validation local. The draft's exact-merge CI runs selected JVM/backend/PostGIS, Wasm/Chromium, performance, native, and screenshot jobs; Ready-only gates remain unchanged. Green lightweight preflight only permits pushing a draft, not marking it Ready. The `check.sh` and `run-web-e2e.sh` entrypoints refuse CI-only execution; this is a workflow guard, not a sandbox against arbitrary direct tool invocations. `tripventory /check` shows the mode. To opt in to local Gradle for one session, set `TRIPVENTORY_VERIFY_MODE=local` when calling the launcher. Always pass the pushed HEAD to `/ci` for one model-free check. For UI, preserve independent review of the affected originals and interactions; unchanged evidence can only be reused by the same reviewer under the existing receipt rules.

## Shared entry point (Linux/cloud and Mac)

From a trusted checkout:

- `bash scripts/next-workflow.sh plan med` selects once and prints the same bounded packet as the Mac launcher. It needs GitHub read access and the canonical Tripventory `origin` for current PR and branch-only claim checks. `plan --ticket TV-123` prepares a named packet only; it does not select or reserve work.
- `bash scripts/next-workflow.sh ci 123 <full-pushed-sha>` checks the exact head once, with bounded diagnosis only when red. It needs GitHub read access; it does not run tests, a model or a retry. The Mac `/ci` exports the helper scripts from its reviewed `origin/main` rather than running a dirty checkout.
- Platform launch, model credentials and session resume remain local. Claim and publication still use the existing authorised workflow; no credential transfer or second claim path is introduced.


When adding a new highest backlog ticket, run `bash scripts/check-digest.sh --context-only` for a quick check that the epic index mentions it. This editor check does not replace full preflight or CI.
