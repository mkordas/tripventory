# Per-ticket implementation status

One file per backlog ticket (`TV-xxx.md`), so parallel PRs never edit the same status text.

- Each file starts with `**Status:** <STATUS>` and then a short verification note.
- `docs/implementation/NEXT_BACKLOG.md` keeps the one-line status per ticket. `IMPLEMENTATION_STATUS.md` keeps the older narrative items and is not extended with new numbered entries.
- Routing (what is next) is derived from `scripts/backlog-item.sh --open`, never stored in docs.
