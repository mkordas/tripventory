---
name: next
description: Claim the next Tripventory ticket, implement, review, open/update PR and verify CI.
---

From repo root apply AGENTS.md once; use CONTEXT_DIGEST only for lookup. Follow relevant binding rules and ticket contracts.

1. Select requested low/med/high (default med; medium/standard=med, advanced=high). Task risk, not reasoning level: low Haiku/Luna Medium, med Hydrogen/Sonnet Medium, high Sol/Neon/Opus Medium. No automatic tier fallback; if spec requires higher-tier decisions, stop before claim and report why. Run `scripts/backlog-item.sh --next <tier>`; no ready → `--doctor`, report actual blocker; lookup error → fix. Parallel allocation: `--wave <tier>`.
2. Rename immediately after selection, before claim: `TV-xxx <short feature name>`. Claude Remote: discover `mcp__claude-code-remote__set_session_title` via ToolSearch if needed; pass own session ID (get_session/context). Other clients: native rename. Disclose unavailable rename.
3. `scripts/backlog-item.sh --claim TV-xxx <branch>`; capture draft URL. Exit 4 → reselect, max 3 claim attempts. Subscribe if supported, else check PR directly. Branch prefix normalized by dispatcher.
4. Implement declared write surfaces only; read-only reuse needs no lane. Fixtures only when permitted. Staged ReleaseRequires: gate publication on hard-dependent integration ticket and `scripts/backlog-item.sh --release-ready TV-xxx`. Update status per AGENTS. Focused test via auto-scoped `scripts/check.sh`; final committed pre-push gate (`bash scripts/preflight.sh`) per AGENTS; no duplicate unfiltered suites.
5. Review entire diff + relevant callers/contracts at actual risk (TEST_STRATEGY review budget); high/extra-high for complex/high-risk, not routine leaves. Use review tool or direct review; disclose pending required independent review. Fix findings, re-review delta/dependencies (full if materially changed/unresolved), rerun applicable checks, push.
6. Write body from PR template; `gh api -X PATCH repos/{owner}/{repo}/pulls/<n> -f title='<type>(<scope>): <summary> (TV-xxx)' -F body=@<file>`. Run `scripts/check-pr-body.sh` on the body file first. Mark ready only after required gates; use ready-for-review tool or `markPullRequestReadyForReview` GraphQL via gh; verify draft status.
7. After push/on wake/before finish check `gh api repos/{owner}/{repo}/pulls/<n> --jq .mergeable_state`; resolve dirty per AGENTS. Monitor CI via `scripts/wait-ci.sh <n>` (and `ci-failures.sh`, never `--watch` raw logs); fix root causes.

Report PR link, readiness, verified CI/merge status, unavailable actions and blockers.
