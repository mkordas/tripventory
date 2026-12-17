---
name: next
description: Claim the next Tripventory ticket, implement, review, open/update PR and verify CI.
---

From repo root apply AGENTS.md once; use CONTEXT_DIGEST only for lookup. Follow relevant binding rules and ticket contracts.

1. Select requested low/med/high (default med; medium/standard=med, advanced=high). Use the configured model for the tier; no model/tier fallback. Run `python3 scripts/next-packet.py --next <tier>` once. Read the ticket, exact linked contracts and relevant symbols; don't dump the backlog, catalogue, or architecture docs. Before claim confirm acceptance, dependencies and write scope; for UI pin the existing design reference, changed states and required views. Unresolved contract, missing prerequisite, oversized scope or no ready ticket → report and stop.
2. Rename to `TV-xxx <short title>` using the client's native rename if available. Claim once with `scripts/backlog-item.sh --claim TV-xxx <branch>`. Record draft URL. A collision, failure or unclear result stops this invocation; no reselection or retry.
3. Implement within declared write surfaces; read-only reuse needs no lane. Use scoped tests with `CHECK_NO_RETRY=1 scripts/check.sh`. Update status per AGENTS and honor fixtures and `--release-ready` gates. Review the complete diff and relevant contracts at actual risk, not the implementation tier; required independent review is never replaced by self-review. After a fix read the delta and affected callers, or re-review fully if the contract or risk materially changed.
4. Commit, then run `bash scripts/preflight.sh --summary-only` once. Keep the local log for detail only when the summary is insufficient. Verify the PR body with `scripts/check-pr-body.sh`, then push and update the draft. A failing or incomplete required local gate stops this pass; don't retry it automatically.
5. Check the pushed SHA using `scripts/wait-ci.sh <pr> --once --summary-only` once per invocation. Inspect only current relevant failures with `scripts/ci-failures.sh`; report pending gates and stop rather than waiting, polling, or starting another model pass. If the branch is dirty, report that it needs a branch update and fresh evidence. Mark ready only after the applicable gates on the correct revision.
6. For UI follow AGENTS and the screenshot registry. First review opens only required originals once. Same reviewer: keep the receipt locally after inspection; on a follow-up use `--since-review` for explicitly unaffected views and inspect the remaining originals. New reviewer or changed behavior/fixtures → inspect the relevant images and test interaction; a receipt is not a design verdict. Missing evidence stays pending.

Report PR/head, gates, one actionable blocker if present, and what remains pending.
