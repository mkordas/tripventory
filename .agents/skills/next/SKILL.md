---
name: next
description: Claim and implement the next ready Tripventory backlog ticket, open and update its pull request, and follow through on review, merge conflicts, and CI. Use when asked to run the Tripventory next-ticket workflow.
---

Run this workflow from the Tripventory repository root. Read `AGENTS.md` and `docs/agent/CONTEXT_DIGEST.md`. Follow the repository's rules for owner approval on changes to identity, propagation, overlap, achievement, privacy, or deletion.

1. Use the requested backlog tier, `standard` or `advanced`, defaulting to `standard`. Run `scripts/backlog-item.sh --next <tier>` and read the printed spec. If the script reports no ready ticket, stop and report that. If lookup fails, resolve the error before picking a ticket.
2. If session renaming is available, set the title to `TV-xxx <short feature name>` before coding.
3. Run `scripts/backlog-item.sh --claim TV-xxx <branch>` with a descriptive kebab-case branch name and capture the draft PR URL. If the script exits with code 4, repeat selection and claim, up to three claim attempts total. If the PR was opened, subscribe to its activity when the session supports it. Otherwise check the PR directly during this run.
4. Implement the ticket and update its status file as required by `AGENTS.md`. Run `scripts/check.sh <module>`, then `scripts/check-changed.sh` before pushing. For UI edits, also run `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`.
5. Write the PR body to a file using `.github/PULL_REQUEST_TEMPLATE.md`, starting with `## What you can try`. Update the PR with `gh api -X PATCH repos/{owner}/{repo}/pulls/<n> -f title='<type>(<scope>): <summary> (TV-xxx)' -F body=@<file>`. Mark it ready using the Codex GitHub ready-for-review tool if available, or GitHub's `markPullRequestReadyForReview` GraphQL mutation via `gh api graphql`. Verify that the PR is out of draft.
6. Review the diff using the available code-review capability and fix every finding. Use high review effort when configurable, reserving extra-high or maximum effort for the changes requiring owner approval. If there is no dedicated review tool, review the diff directly against the ticket and repository rules. Re-run the applicable checks and push corrections.
7. Check `gh api repos/{owner}/{repo}/pulls/<n> --jq .mergeable_state` after each push, on wake, and before finishing. If it is `dirty`, fetch and merge `origin/main` into the PR branch following `AGENTS.md`, rerun checks, push, and recheck. Monitor CI, diagnose failures with `scripts/ci-failures.sh <n>`, and fix the root causes.

Report the PR link, review readiness, and verified CI and merge status. Disclose any unavailable session actions or remaining blockers.
