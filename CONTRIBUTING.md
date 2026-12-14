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
- Branches: short, human-readable and meaningful kebab-case names that say what the change does, such as `overview-flag-rarity` or `fix-route-year-filter`; the same rule for humans and agents (no random ids or generated suffixes); never push to `main`.

## Behavioral review gate

All contributors (human and automated) follow [Product Principles §4](docs/architecture/PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory) and the [cross-feature regression gate](docs/testing/TEST_STRATEGY.md#cross-feature-regression-gate). Complete the applicable evidence fields in the PR template. A successful build alone does not demonstrate correct identity/facets, evidence parity, atomic writes, retries or cross-screen consistency. Do not approve with an applicable untested invariant; record the actual verification or blocker.
