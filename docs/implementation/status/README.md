# Per-ticket implementation status (zero-conflict parallel log)

One file per ticket (`docs/implementation/status/TV-xxx.md`), so parallel PRs never collide on shared markdown files.

1. Start each file with `**Status:** IMPLEMENTED` (plus verification note, tests added, and known limits).
2. `scripts/backlog-item.sh` reads `docs/implementation/status/TV-xxx.md` first (falling back to `NEXT_BACKLOG.md`), so **feature PRs must NOT edit `NEXT_BACKLOG.md`, `IMPLEMENTATION_STATUS.md`, `TEST_STRATEGY.md`, or `CONTEXT_DIGEST.md`** merely to mark a ticket done or append test notes.
3. Routing state (what is ready/next/parallel) is computed live via `scripts/backlog-item.sh --ready` / `--next` / `--wave`.
