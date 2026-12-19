# Tripventory local launcher (macOS)

The optional launcher preserves the existing interactive setup: OpenCode Go/GLM for MED, ChatGPT sign-in for HIGH, and one non-iCloud worktree per invocation. It does not configure credentials, install Codex, run Docker, select another ticket, or merge.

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

- `tripventory /next med`: fetch main, create a local worktree, select exactly one ticket and save its bounded packet before starting Codex. The interactive agent checks acceptance and claims only that ticket, once. No eligible ticket, failure, or collision starts a replacement. Separate worktrees and the local claim lock still apply; the remote claim is authoritative. The launcher suppresses incidental Git maintenance only for its interactive session. Push explicitly to the existing draft branch without setting upstream. If a Git metadata permission error occurs, stop at that step and keep the existing draft and worktree: request one-time approval only for the blocked action if needed; do not make a new claim or delete a lock.
- The launcher records its real client, routed model, selected tier and reasoning effort when creating the claim. The public `session_id` is a new claim correlation ID, never a provider session ID, private URL or credential. Keep the claim metadata in the final PR body and ticket status.
- `tripventory /ci <pr> <full-pushed-sha>`: read the current CI verdict once, with bounded diagnostics if red. No Codex process, no retry, no merge. An unavailable hosted runner is infrastructure, not a test failure. Refresh `origin/main` manually when updating the installed tools.
- `tripventory /resume med|high <worktree>`: resume in the same context. It does not select or claim again. Pre-migration worktrees can resume existing claimed work, but cannot claim a new ticket through this launcher. CI-only resume refuses worktrees without the current verification guards before starting Codex; preserve any uncommitted changes and integrate reviewed `origin/main` according to the branch-update policy (no rebase or force-push), then resume. Alternatively explicitly use `TRIPVENTORY_VERIFY_MODE=local tripventory /resume med|high <worktree>` if local builds are acceptable. The launcher never updates the existing worktree itself.

The Mac launcher defaults to `ci-only`. `tripventory /next med` and `/next high` keep Git/merge checks, script and data validation, and PR-body validation local. The draft's exact-merge CI runs selected JVM/backend/PostGIS, Wasm/Chromium, performance, native, and screenshot jobs; Ready-only gates remain unchanged. Green lightweight preflight only permits pushing a draft, not marking it Ready. The `check.sh` and `run-web-e2e.sh` entrypoints refuse CI-only execution; this is a workflow guard, not a sandbox against arbitrary direct tool invocations. `tripventory /check` shows the mode. To opt in to local Gradle for one session, set `TRIPVENTORY_VERIFY_MODE=local` when calling the launcher. Always pass the pushed HEAD to `/ci` for one model-free check. For UI, preserve independent review of the affected originals and interactions; unchanged evidence can only be reused by the same reviewer under the existing receipt rules.

## Shared entry point (Linux/cloud and Mac)

From a trusted checkout:

- `bash scripts/next-workflow.sh plan med` selects once and prints the same bounded packet as the Mac launcher. It needs GitHub read access and the canonical Tripventory `origin` for current PR and branch-only claim checks. `plan --ticket TV-123` prepares a named packet only; it does not select or reserve work.
- `bash scripts/next-workflow.sh ci 123 <full-pushed-sha>` checks the exact head once, with bounded diagnosis only when red. It needs GitHub read access; it does not run tests, a model or a retry. The Mac `/ci` exports the helper scripts from its reviewed `origin/main` rather than running a dirty checkout.
- Platform launch, model credentials and session resume remain local. Claim and publication still use the existing authorised workflow; no credential transfer or second claim path is introduced.
