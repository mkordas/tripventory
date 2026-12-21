# Commit and PR conventions

## Commit subject

`<type>(<scope>): <imperative summary> (TV-xxx)`

- type: `feat` `fix` `perf` `refactor` `test` `docs` `ci` `build` `style` `chore`
- Scope is optional and lowercase (`flights`, `auth`, `e2e`, ...). Use `(TV-xxx)` for product work; repository maintenance without a ticket may omit it.
- lowercase start, no period, max 72 chars; `!` after type for breaking changes
- Add a commit body when the reason is not obvious. Preserve permitted authorship trailers such as `Co-Authored-By`; never publish private provider session identifiers, URLs or credentials. Keep the separately required claim metadata block unchanged.

Example: `feat(flights): add flight by flight number (TV-104)`

## Pull requests

- Title uses the same format (CI-enforced); one topic per PR.
- Body follows `.github/PULL_REQUEST_TEMPLATE.md`.
- Merge with a merge commit, so every branch commit must follow the subject format.
- Branches: short, human-readable and meaningful kebab-case names that say what the change does, such as `overview-flag-rarity` or `fix-route-year-filter`; the same rule for humans and agents (no random ids or generated suffixes); never push to `main`.

## New product tasks

A feature missing from the backlog may add a new ticket and its implementation in the same draft PR. Use a free TV number under normal coordination, and check the backlog, open PRs and active claims for overlap. In the ticket, state the user problem, the relevant [Product Vision](docs/product/PRODUCT_VISION.md) or accepted owner decision, scope and non-goals, dependencies, and testable acceptance criteria. Use the same ID in the PR and implementation status. The same-PR path is only for authorized new work; it does not replace `/next` or `--claim-direct` for an existing ticket, or let a contributor claim work already in progress. Do not treat this as approval to change the vision or bypass release gates.

## Behavioral review gate

For product changes, review vision alignment separately from technical correctness. Cite the applicable vision or owner decision, then verify the user scenario and acceptance evidence at the reviewed revision. Name any gap and its next step; a green check does not prove that the PR delivers the intended product outcome.

All contributors (human and automated) follow [Product Principles §4](docs/architecture/PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory) and the [cross-feature regression gate](docs/testing/TEST_STRATEGY.md#cross-feature-regression-gate). Complete the applicable evidence fields in the PR template. A successful build alone does not demonstrate correct identity/facets, evidence parity, atomic writes, retries or cross-screen consistency. Do not approve with an applicable untested invariant; record the actual verification or blocker.
