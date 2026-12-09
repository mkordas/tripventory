# Per-ticket implementation status (zero-conflict parallel log)

One file per ticket (`docs/implementation/status/TV-xxx.md`), so parallel PRs never collide on shared markdown files.

1. Start each file with `**Status:** IMPLEMENTED` (plus verification note, tests added, and known limits).
2. `scripts/backlog-item.sh` reads `docs/implementation/status/TV-xxx.md` first (falling back to `NEXT_BACKLOG.md`), so **feature PRs must NOT edit `NEXT_BACKLOG.md`, `IMPLEMENTATION_STATUS.md`, `TEST_STRATEGY.md`, or `CONTEXT_DIGEST.md`** merely to mark a ticket done or append test notes.
3. Routing state (what is ready/next/parallel) is computed live via `scripts/backlog-item.sh --ready` / `--next` / `--wave`.
4. **Claiming:** `scripts/backlog-item.sh --claim TV-xxx` writes `**Status:** IN_PROGRESS (claimed <date>)` on a fresh branch and opens a draft PR. Change it to `IMPLEMENTED ...` in the same PR when done. `--ready/--next/--wave` treat open PRs and pushed `tv-xxx-*` branches as claims.
