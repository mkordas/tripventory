# Commit and pull request conventions

Applies to humans and agents. Chosen from the repository history: Conventional Commits
were the most common labelled style (`feat`, `fix`, `test`, `docs`, `ci`, ...), while
untyped subjects made history hard to scan and impossible to filter.

## Commit subject

```
<type>(<scope>)<!>: <imperative summary> (TV-xxx)
```

- **type** (required): `feat`, `fix`, `perf`, `refactor`, `test`, `docs`, `ci`, `build`, `style`, `chore`.
  Use `feat`/`fix` only for user-visible behaviour; `refactor` must not change behaviour.
- **scope** (optional, lowercase, comma-separated if needed): the feature package or area, e.g.
  `flights`, `airports`, `auth`, `maps`, `sights`, `road-trips`, `i18n`, `offline`, `e2e`, `ios`, `android`, `web`, `backend`, `ci`.
- **summary**: imperative mood ("add", not "added"), lowercase start, no trailing period, at most 72 characters in total.
- **backlog id** (optional, at the end): `(TV-101)` or `(TV-030, TV-033)` when the change implements or records a backlog item.
- `!` after the type/scope marks a breaking API or data change; explain it in the body with a `BREAKING CHANGE:` line.

Examples:

```
feat(flights): add flight by flight number (TV-104)
fix(ci): run smoke e2e on Chromium only for pull requests
refactor(app): split App.kt below the static data limit
docs: record owner decision on transit limit (TV-100)
```

## Commit body and trailers

- Body is optional for small changes; for non-obvious ones explain **why**, not what.
- Keep one logical change per commit. Review fixes go into the commit they fix when
  the branch is not yet reviewed; otherwise use `fix(<scope>): address review findings`.
- Agent-authored commits end with the trailers the tooling provides
  (`Co-Authored-By: ...`, `Claude-Session: ...`). Never put a model identifier anywhere else.
- Never include secrets, personal travel data or booking emails in a message.

## Branches

- `claude/<topic>-<id>` for agent sessions; `feat/<topic>`, `fix/<topic>` or `docs/<topic>` for humans.
- Branch from `main`; do not push to `main` directly.

## Pull requests

- **Title** uses the same format as a commit subject (CI enforces it), e.g.
  `feat(flights): add flight by flight number (TV-104)`. One PR = one reviewable topic.
- **Description** follows `.github/PULL_REQUEST_TEMPLATE.md`: summary, changed files/areas,
  test commands, artifacts, known limitations, follow-ups (mirrors the Definition of done in `AGENTS.md`).
- Open as draft until the relevant checks pass; mark ready for review afterwards.
- Merge with a **merge commit** (current practice, keeps stepwise history), so every commit
  on the branch must itself follow the subject format above. Do not force-push shared branches.
- Changes to canonical identity, visit propagation, overlap semantics, achievements, privacy
  defaults or deletion semantics need explicit owner approval noted in the PR (see `AGENTS.md`).

## Local help

```bash
git config commit.template .gitmessage
```
