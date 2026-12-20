# Model, effort and capability guide

Execution guidance, not an architectural dependency. Tiers (`low`/`med`/`high`) stay the dispatch
mechanism; profiles recommend a model and effort. Update the two tables when prices, models or capabilities
change; every ticket picks up the change through its `Run:` profile, so no ticket edits are needed.
`scripts/backlog-item.sh --doctor` validates both tables in CI. A launcher never switches models: it declares
the models it runs, selection returns only tickets that recommend one of them, and the ticket sets the effort.
The Mac launcher keeps its pinned model per tier (`low` and `med` → GLM-5.3, `high` → GPT-6.2 Sol).

## How a ticket names its run

```text
- **Run:** <profile> · Needs: <capability>, ... · Why: <one clause>
```

`scripts/backlog-item.sh --next` and direct lookup by `TV-xxx` expand the profile into the primary model
and effort, economical alternative and stronger fallback. `--ready` and `--wave` show the primary
recommendation in their compact inventory. `--doctor` rejects a
malformed `Run:` line, or one that hands the work to a model that cannot do it, and reports missing profiles
for remaining legacy tickets. Unprofiled tickets stay in the inventory and are still claimable explicitly after
checking their requirements; automatic dispatch skips them. Existing reservations are unchanged. Add a profile
before returning a legacy ticket to automatic selection. An optional `Model: <name> <effort>` clause overrides
the recommended primary for that ticket only; the name must be in the model table.

Four separate concepts; do not infer one from another:

1. **Priority** (`P0`–`P2`): user and release value.
2. **Tier** (`Low`/`Med`/`High`): how much unresolved judgement the change still needs. A ticket whose
   schema, API, algorithm and acceptance are pinned in its contract is `Low` or `Med` even when the area is
   sensitive; `High` is for work that must still decide something.
3. **Needs**: hard prerequisites the agent must provide. A ticket's effective needs are its `Needs:` plus
   its profile's `Requires`.
4. **Profile**: the cheapest model and effort expected to deliver an accepted PR reliably.

## Capability vocabulary (`Needs:`)

Every agent is assumed to have repository access, file editing, a terminal and CI. List only these extra
prerequisites. An agent that lacks one must stop before claiming the ticket.

| Need | Meaning | Not satisfied by |
|---|---|---|
| `web` | Live internet research with real, cited URLs | Memory, a cached dossier, guessed URLs |
| `vision` | The **model** opens and judges PNG/JPEG screenshots or renders | Reading test names, alt text, hashes, or a text-only model whose client can download images |
| `render` | The **environment** can produce current rendered UI: `scripts/screenshots.sh <PR>`, a CI capture or a running demo | A passing CI job or an old PR's images |
| `docker` | Local Docker for Testcontainers/PostGIS | CI-only verification (then use CI and say so) |
| `device` | Android emulator/device or macOS with Xcode | Web-only checks |
| `owner` | An owner decision, credential or participation needed **before meaningful agent work can proceed** | Agent judgement or a later review of an agent-produced proposal |

A proposal, calibration, audit or draft that can be prepared without an owner decision should not require
`owner` for dispatch. Record the later approval explicitly in its acceptance/release gate, or in the
separate approval ticket. The agent may prepare evidence, but must keep unresolved approvals, authorizations
and release gates pending; never change protected versions, identities or policies without required approval.

`render` is screenshot **generation**; `vision` is visual **inspection**. A CI or registry ticket that only
produces captures needs `render`. Any ticket whose acceptance depends on judging pixels (layout, hierarchy,
art, overflow at 200 % text) needs `vision`, which a model either has or lacks. A text-only model can never
satisfy `vision`, so the doctor rejects a profile or ticket that would hand vision work to one.

### Declaring an agent

- `TRIPVENTORY_CAPS`: `none` or a comma list from the vocabulary (for example `web,vision,render`).
  Any other value (unknown names, empty entries, duplicates) is rejected with exit 2, including during
  `--claim` and `--claim-direct`. Direct calls with the variable unset keep legacy behavior and print the
  needs for a manual check. The Mac launcher defaults to no extra capabilities unless you set them; on the
  text-only GLM-5.3 route it removes `vision` even if inherited from a shared shell, before both selection and
  claim.
- `TRIPVENTORY_MODELS`: comma list of the Claim IDs the agent can launch. Selection then returns only tickets
  that recommend one of them as override, primary or an economical choice. `vision` together with only text-only
  models is rejected, and so is a `TRIPVENTORY_CLAIM_MODEL` outside the list.
- An invalid or missing profile or model table blocks automatic dispatch (exit 2) and claims (exit 4) until it
  is fixed. Claim validation reads the guide and backlog from the same pinned revision.
- **Claim gate.** `--claim` and `--claim-direct` of a ticket with a `Run:` line need `TRIPVENTORY_CLAIM_MODEL`
  and `TRIPVENTORY_CLAIM_REASONING_EFFORT`, plus `TRIPVENTORY_CAPS` covering every effective need. The claim
  is refused (exit 4, nothing written) when:
  - a declaration is missing;
  - the model is not the ticket's override, primary or an economical choice;
  - the effort is unsupported by the model or below the recommended effort;
  - the model lacks `vision` for a vision ticket.

  Unset is never read as "can do everything". Tickets without `Run:` keep explicit legacy claims.

## Models

Prices are list USD per million input/output tokens, read on 2026-12-19 (see Sources). They change often:
verify before large batches. Flat-rate subscriptions (OpenCode Go, ChatGPT, Claude plans) make marginal cost
near zero until limits are hit; prefer them for long agentic runs. `Vision` records whether the model accepts
and reasons over images; `no` also covers "not confirmed", so unconfirmed models never receive vision work.

<!-- models:start -->
| Model | Claim ID | Vision | Efforts | Price in/out | Notes |
|---|---|---|---|---|---|
| Claude Haiku 5.5 | `claude-haiku-5-5` | yes | low, medium, high, xhigh, max | 0.10 / 0.50 | prompts up to 100K tokens (0.50 / 2.50 beyond) |
| GPT-6 Luna | `gpt-6-luna` | yes | medium, high | 0.10 / 0.50 | included in OpenCode Go; weak vision ranking |
| GLM-5.3 | `glm-5.3` | no | medium, high | 1.40 / 4.40 | text-only; included in OpenCode Go (USD 10/month); owner's `med` launcher |
| Gemini 4 Hydrogen | `gemini-4-hydrogen` | yes | low, medium, high | 1.50 / 7.50 | cheapest multimodal coding model here |
| GPT-6.2 Sol | `gpt-6.2-sol` | yes | low, medium, high, xhigh | 2 / 10 | ChatGPT plan through Codex; owner's `high` launcher |
| Claude Sonnet 5.5 | `claude-sonnet-5-5` | yes | low, medium, high, xhigh, max | 2 / 10 | API default effort is high |
| Grok 4.7 | `grok-4.7` | no | low, medium, high, xhigh | 2 / 6 | image input not confirmed; high token use per task reported |
| Gemini 4 Neon | `gemini-4-neon` | yes | low, medium, high | 3 / 15 | between Hydrogen and Carbon |
| Gemini 4 Carbon | `gemini-4-carbon` | yes | low, medium, high | 4 / 20 | raised from 2 / 10 on 2026-12-01 |
| Claude Opus 5.5 | `claude-opus-5-5` | yes | low, medium, high, xhigh, max | 4 / 20 | API default effort is medium |
| GPT-6.3 Astra | `gpt-6.3-astra` | yes | low, medium, high, xhigh | 8 / 40 | 16 / 60 above 272K input; same price as 6.2 Astra |
| GPT-6.2 Astra | `gpt-6.2-astra` | yes | low, medium, high, xhigh | 8 / 40 | superseded by GPT-6.3 Astra at the same price |
| Claude Fable 5.2 | `claude-fable-5-2` | yes | low, medium, high, xhigh, max | 8 / 40 | most capable widely released Claude |
<!-- models:end -->

## Profiles

`Requires` lists needs every model in the row must meet and every ticket of the profile inherits.
Economical alternatives may be separated by semicolons; all are eligible for a fresh claim at their own listed effort. The primary and fallback remain single models.

<!-- profiles:start -->
| Profile | Use for | Requires | Primary | Effort | Economical alternatives | Stronger fallback |
|---|---|---|---|---|---|---|
| mech | Low: fully specified text edits: docs, data plumbing, scripts, fixtures; no visual judgement | — | GLM-5.3 | medium | GPT-6 Luna · medium; Claude Haiku 5.5 · medium | GPT-6.2 Sol · medium |
| ui-lite | Low: fully specified UI edits (copy, registry views, spacing) accepted by inspecting screenshots | vision, render | Gemini 4 Hydrogen | medium | Claude Haiku 5.5 · high | Claude Sonnet 5.5 · medium |
| code | Low or Med: code inside pinned contracts (backend, shared, Compose logic, scripts) without visual acceptance | — | GLM-5.3 | high | GPT-6 Luna · high | GPT-6.2 Sol · medium |
| ui | Med: Compose UI against a pinned design reference, judged on screenshots | vision, render | Claude Sonnet 5.5 | medium | Gemini 4 Hydrogen · medium | Claude Opus 5.5 · high |
| design | High: unresolved visual direction, signature screens, art direction | vision, render | Claude Opus 5.5 | high | Claude Sonnet 5.5 · high; Gemini 4 Neon · high | Claude Fable 5.2 · high |
| arch | High: cross-module semantics still to decide, concurrency, algorithms without a pinned contract | — | GPT-6.2 Sol | medium | GLM-5.3 · high; Gemini 4 Neon · high | GPT-6.3 Astra · medium |
| secure | Any tier: auth, privacy, share tokens, deletion, abuse limits, location | — | GPT-6.2 Sol | high | (none: do not economise) | GPT-6.3 Astra · high |
| research | Med: sourced editorial judgement (ratings, guidance) | web | Claude Sonnet 5.5 | medium | GLM-5.3 · high | Claude Opus 5.5 · high |
| verify | Low: look up one listed fact per record in a named primary source, or record it as unknown; no editorial judgement | web | GLM-5.3 | high | GPT-6 Luna · high | Claude Sonnet 5.5 · medium |
| art | Original SVG place art against the golden set | vision, render | Claude Sonnet 5.5 | high | Gemini 4 Hydrogen · high | Claude Opus 5.5 · high |
| ops | CI, workflows, release scripts, screenshot generation without judging images | — | GLM-5.3 | high | GPT-6 Luna · high | GPT-6.2 Sol · medium |
| review | Independent review, UI included; use a different family from the implementer | vision | GPT-6.2 Sol | medium | Gemini 4 Neon · medium | Claude Opus 5.5 · high |
<!-- profiles:end -->

### Why these defaults

- **GLM-5.3** is the owner's flat-rate `med` model with the most history here (13 recorded claims). It is
  text-only, so it appears only in profiles without `vision`: `mech`, `code`, `ops`, and as the economical
  choice for `arch` and `research`.
- **GPT-6.2 Sol** (ChatGPT plan, vision) leads `arch`, `secure` and `review`. Use `medium`; `high` roughly
  doubles reasoning tokens with little gain on well-specified tickets, so it is kept for security work.
- **GPT-6.3 Astra** is the stronger fallback for `arch` and `secure`: it leads Sol on reported coding and vision
  results and runs in the same Codex client, so a launcher can escalate without new credentials. At 8 / 40 it is
  never a primary choice.
- **Gemini 4 Hydrogen** is the cheapest model that can judge screenshots, so it leads `ui-lite` and is the
  economical choice for `ui` and `art`. **Gemini 4 Neon** is the cross-family economical reviewer and an
  alternative at high effort for architecture and design. Keep the existing primary choices and measure
  outcomes before promoting Neon; vision and independent review requirements still apply.
  **Gemini 4 Carbon** costs as much as Claude Opus 5.5 with no evidence in this repository, so no profile uses
  it yet; it remains a valid claim label.
- **Claude Sonnet 5.5** leads `ui`, `research` and `art`. Pinned Compose work against a design reference
  rewards reliable instruction-following more than the small price gap to Hydrogen.
- **Claude Opus 5.5** owns premium design judgement and is the fallback after a failed cheaper visual
  attempt. **Claude Fable 5.2** only resolves a design direction that Opus could not.
- **Claude Haiku 5.5 / GPT-6 Luna** suit fully specified edits but are untested here; they are economical
  alternatives only. Escalate on the first rejected review.
- **Grok 4.7** has no confirmed image input and reportedly high token use per task; no profile uses it.

### Launchers and `/next`

A launcher exports `TRIPVENTORY_MODELS` (and, when known, `TRIPVENTORY_CAPS`). The Mac launcher exports the
one model pinned to the requested tier. Selection then returns only tickets whose Run line names that model
as override, primary or an economical choice. The launcher takes the effort from that slot with
`TRIPVENTORY_MODELS=<id> scripts/backlog-item.sh --run-model TV-xxx` (prints `<model> <effort>`), refuses a
ticket that recommends another model, and records the same model and effort in the claim. The stronger
fallback slot is for escalating a ticket that is already claimed, never for a fresh claim. A `Med` ticket whose
profile lists neither GLM-5.3 nor another model the launcher runs (for example `secure`, `ui`, `research`)
is left to a direct client that runs a recommended model.

A direct client declares its actual model and available capabilities before requesting a packet.
For automatic selection, `TRIPVENTORY_MODELS` is required; absent `TRIPVENTORY_CAPS` means no extra
capabilities. The selector skips incompatible tickets in the requested tier in the same selection, never
relaxing dependencies, lanes or capabilities. The claim still enforces the required effort. A named ticket that is incompatible must not be claimed.
If no eligible ticket exists, stop; never retry an uncertain claim or switch tiers automatically.

### Cost per accepted PR, not per token

- Escalate one step (primary or economical → stronger fallback) after **one** rejected review or failed CI
  root-cause attempt on the same ticket. Do not retry the same cheap model a third time.
- Promote the economical alternative to primary only on the evidence rule below.
- A `High` tier does not require the strongest model: the tier reflects open judgement, the profile reflects the
  cheapest reliable executor for that risk.
- Front-load judgement into the ticket contract (schema, API, algorithm, acceptance with view IDs). A pinned
  contract lets a `Med` ticket run on `code` or `ui` instead of `arch` or `design`, which is the largest
  saving available.
- Record the actual model and effort in the claim metadata. Do not quote invented rates.
- **Measure from what claims already publish.** `scripts/model-outcomes.py [--days 90] [--json]` reads the
  claim metadata in closed PR bodies, the PR commits, their check runs and the PR reviews. It reports, per
  profile, model and effort:
  - attempts and merges; a PR without its claim commit, or a merged PR without any decisive completed check
    after its claim, is skipped as unmeasurable. Abandoned claims are still counted.
  - the first-pass rate: merged with no red pushed head and no `CHANGES_REQUESTED` review. A head is red when
    a completed check ends `failure`, `timed_out`, `action_required` or `startup_failure`; cancelled, skipped
    and unfinished runs do not count. Independent reviews recorded only in a PR body or status file are
    invisible to it, because agents share the owner's account and cannot request changes on its PRs, so the
    rate is an upper bound. Read it with the review verdicts in the PRs it lists before moving a recommendation.
  - median fix pushes, where a fix push is a head pushed after a red head or a requested change. Draft
    progress, status commits and merges of `main` on a green branch are not fixes.
  - median hours to merge
  - an estimated cost per merged PR at list price. Abandoned attempts count towards the merges they preceded.
  The cost uses fixed token budgets per tier, so it ranks models; it is not an invoice. Flat-rate plans cost less.
- **Change a recommendation only on enough evidence.** A profile's primary moves when both models have at least
  10 claims of that profile in the last 90 days, and the alternative's first-pass rate is at least 15 points
  higher or its estimated cost per merged PR at least 25 % lower at an equal or better first-pass rate.
  Record the report in the PR that changes the table. There is no dashboard, store or scheduled job.

### Sources (read 2026-12-19; third-party unless stated)

- Claude models, prices and effort levels: Anthropic API reference bundled with Claude Code (cached
  2026-11-03) and <https://platform.claude.com/docs/en/about-claude/pricing>
- GPT-6.3 Astra: <https://www.getmaxim.ai/bifrost/llm-cost-calculator/model/gpt-6.3-astra>,
  <https://mixroute.ai/blog/gpt-6-3-astra-api-pricing/>, <https://visionindex.ai/compare/gpt-6-2-sol-vs-gpt-6-3-astra/>
- GPT-6.2 Sol and Astra: <https://www.requesty.ai/blog/gpt-6-2-sol-astra-pricing-benchmarks>,
  <https://atomicagent.io/blog/gpt-6-2/>
- GPT-6 Luna image input (OpenAI): <https://developers.openai.com/api/docs/models/gpt-6-luna.md>;
  price: <https://getdeploying.com/llms/gpt-6-luna>
- Gemini 4 IDs and prices: <https://www.morphllm.com/gemini-api-pricing>,
  <https://www.maximem.ai/blog/gemini-api-pricing-2026>, <https://benchlm.ai/google/api-pricing>
- Gemini 4 image input: <https://deepmind.google/models/model-cards/gemini-4-carbon/>,
  <https://artificialanalysis.ai/models/gemini-4-carbon-medium>, <https://syntx.ai/blog/gemini-4-neon-hydrogen>
- GLM-5.3 text-only (GLM-5.3-Flash adds images): <https://www.siliconflow.com/blog/glm-5-3-vs-flash-coding>,
  <https://docs.z.ai/guides/vlm/glm-5.3-flash>; price: <https://openrouter.ai/z-ai/glm-5.3>
- Grok 4.7: <https://docs.x.ai/docs/models/grok-4.7>, <https://www.eesel.ai/blog/grok-4-7-pricing>
- OpenCode Go plan contents: <https://opencode.ai/console/go>, <https://www.bitdoze.com/opencode-go-plan/>
