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

- `tripventory /next med`: fetch main, create a local worktree, select exactly one ticket and save its bounded packet before starting Codex. The interactive agent checks acceptance and claims only that ticket, once. No eligible ticket, failure, or collision starts a replacement. Separate worktrees and the local claim lock still apply; the remote claim is authoritative.
- The launcher records its real client, routed model, selected tier and reasoning effort when creating the claim. The public `session_id` is a new claim correlation ID, never a provider session ID, private URL or credential. Keep the claim metadata in the final PR body and ticket status.
- `tripventory /ci <pr> <full-pushed-sha>`: read the current CI verdict once, with bounded diagnostics if red. No Codex process, no retry, no merge. An unavailable hosted runner is infrastructure, not a test failure. Refresh `origin/main` manually when updating the installed tools.
- `tripventory /resume med|high <worktree>`: resume in the same context. It does not select or claim again. Pre-migration worktrees can resume existing claimed work, but cannot claim a new ticket through this launcher.

The Mac launcher defaults to `ci-only`. `tripventory /next med` and `/next high` keep Git/merge checks, script and data validation, and PR-body validation local. The draft's exact-merge CI runs selected JVM/backend/PostGIS, Wasm/Chromium, performance, native, and screenshot jobs; Ready-only gates remain unchanged. Green lightweight preflight only permits pushing a draft, not marking it Ready. `tripventory /check` shows the mode. To opt in to local Gradle for one session, set `TRIPVENTORY_VERIFY_MODE=local` when calling the launcher. Always pass the pushed HEAD to `/ci` for one model-free check. For UI, preserve independent review of the affected originals and interactions; unchanged evidence can only be reused by the same reviewer under the existing receipt rules.
