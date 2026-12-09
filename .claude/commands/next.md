---
description: Take the next backlog ticket end-to-end (title, claim, draft PR, subscribe, implement)
argument-hint: [sonnet|haiku]
---

Run the full backlog loop now, without asking questions. Model for dispatch: $ARGUMENTS (use `haiku` if empty).

1. Run `scripts/backlog-item.sh --next <model>` and read the printed spec. If nothing is ready, stop and report that.
2. Right after step 1, before writing any code, call `get_session` with no arguments to get your session_id, then call `set_session_title` with the title `TV-xxx <short feature name>`. This stops the chat list showing "next".
3. Run `scripts/backlog-item.sh --claim TV-xxx <branch>`. It prints the draft PR URL. Exit code 4 means someone else already claimed it: run `--next` again (max 3 tries).
4. Immediately call `subscribe_pr_activity` on that PR (owner and repo from the repository, pullNumber from the URL). Do not ask first.
5. Implement the ticket following `AGENTS.md`. Test with `scripts/check.sh <module>`, then `scripts/check-changed.sh` before pushing (add the web E2E smoke run for UI edits).
6. Write the PR body from `.github/PULL_REQUEST_TEMPLATE.md`, starting with `## What you can try`, to a file. Then update the PR and mark it ready with `gh api` (`gh pr` is refused here):
   - `gh api -X PATCH repos/{owner}/{repo}/pulls/<n> -f title="<type>(<scope>): <summary> (TV-xxx)" -F body=@<file>`
   - `gh api repos/{owner}/{repo}/pulls/<n>/ccr/ready_for_review` (the endpoint AGENTS.md lists; if it fails, check its HTTP method in the CCR docs).
7. Invoke the code-review skill with level `high` on the diff and fix every finding. Use `xhigh` or `max` only for identity, propagation, overlap, achievement, privacy, or deletion changes, as `AGENTS.md` lists.
8. Check `gh api repos/{owner}/{repo}/pulls/<n> --jq .mergeable_state`. If it is `dirty`, run `git fetch origin main`, merge `origin/main` (never rebase), re-run checks, and push. Check CI with `scripts/ci-failures.sh <n>` and fix root causes; never skip tests.

Finish by reporting the PR link and its status.
