# Commit and PR conventions

## Commit subject

`<type>(<scope>): <imperative summary> (TV-xxx)`

- type: `feat` `fix` `perf` `refactor` `test` `docs` `ci` `build` `style` `chore`
- scope and `(TV-xxx)` optional; scope lowercase (`flights`, `auth`, `e2e`, ...)
- lowercase start, no period, max 72 chars; `!` after type for breaking changes
- body only when the why is non-obvious; keep agent trailers (`Co-Authored-By`, `Claude-Session`)

Example: `feat(flights): add flight by flight number (TV-104)`

## Pull requests

- Title uses the same format (CI-enforced); one topic per PR.
- Body follows `.github/PULL_REQUEST_TEMPLATE.md`.
- Merge with a merge commit, so every branch commit must follow the subject format.
- Branches: `claude/<topic>-<id>` (agents), `feat|fix|docs/<topic>` (humans); never push to `main`.
