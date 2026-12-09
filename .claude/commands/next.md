---
description: Take the next backlog ticket end-to-end (title, claim, draft PR, subscribe, implement)
argument-hint: [sonnet|haiku]
---

Run the full backlog loop now, without asking questions. Model for dispatch: $ARGUMENTS (use `haiku` if empty).

1. Run `scripts/backlog-item.sh --next <model>` and read the printed spec. If nothing is ready, stop and report that.
2. Call `get_session` with no arguments to get your session_id, then call `set_session_title` with the title `TV-xxx <short feature name>`. Do this before any other work so the chat list shows the feature, not "next".
3. Run `scripts/backlog-item.sh --claim TV-xxx <branch>`. It prints the draft PR URL. Exit code 4 means someone else already claimed it: run `--next` again (max 3 tries).
4. Immediately call `subscribe_pr_activity` on that PR (owner and repo from the repository, pullNumber from the URL). Do not ask first.
5. Implement the ticket following `AGENTS.md`. Test with `scripts/check.sh <module>`, then `scripts/check-changed.sh` before pushing (add the web E2E smoke run for UI edits).
6. Replace the PR body with `.github/PULL_REQUEST_TEMPLATE.md`, starting with `## What you can try`. Set the PR title to `<type>(<scope>): <summary> (TV-xxx)` and mark it ready for review.
7. Run `/code-review high` on the diff and fix every finding. Use `xhigh` or `max` only for identity, propagation, overlap, achievement, privacy, or deletion changes, as `AGENTS.md` lists.
8. Check `gh api repos/{owner}/{repo}/pulls/<n> --jq .mergeable_state`. If it is `dirty`, merge `origin/main` (never rebase), re-run checks, and push. Check CI with `scripts/ci-failures.sh <n>` and fix root causes; never skip tests.

Finish by reporting the PR link and its status.
