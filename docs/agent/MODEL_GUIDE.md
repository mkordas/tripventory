# Model, effort and capability guide

Execution guidance, not an architectural dependency. Tiers (`low`/`med`/`high`) stay the dispatch
mechanism; profiles recommend a model and effort. The Mac launcher still uses its existing pinned model
per tier; it does not switch models based on the recommendation. Update this table when recommendations
change, without editing every ticket.

## How a ticket names its run

```text
- **Run:** <profile> · Needs: <capability>, ... · Why: <one clause>
```

`scripts/backlog-item.sh` expands the profile into the concrete primary model and effort, the economical
alternative and the stronger fallback (`--next`, `--ready`, `--wave`, `TV-xxx`). `--doctor` rejects a
malformed `Run:` line and reports missing profiles for remaining legacy tickets. Unprofiled tickets stay
in the inventory and are still claimable explicitly after checking their requirements; automatic dispatch
skips them. Existing reservations are unchanged. Add a profile before returning a legacy ticket to automatic
selection. An optional `Model: <name> <effort>` clause overrides the recommendation for that ticket only.

Four separate concepts; do not infer one from another:

1. **Priority** (`P0`–`P2`): user and release value.
2. **Tier** (`Low`/`Med`/`High`): reasoning risk of the change.
3. **Needs**: hard prerequisites the agent environment must provide.
4. **Profile**: the cheapest model and effort expected to deliver an accepted PR reliably.

## Capability vocabulary (`Needs:`)

Every agent is assumed to have repository access, file editing, a terminal and CI. List only these extra
prerequisites. An agent that lacks one must stop before claiming the ticket.

| Need | Meaning | Not satisfied by |
|---|---|---|
| `web` | Live internet research with real, cited URLs | Memory, a cached dossier, guessed URLs |
| `vision` | Can open and judge PNG/JPEG screenshots or renders | Reading test names, alt text or file hashes |
| `render` | Can obtain current rendered UI: `scripts/screenshots.sh <PR>` or a running demo | A passing CI job or an old PR's images |
| `docker` | Local Docker for Testcontainers/PostGIS | CI-only verification (then use CI and say so) |
| `device` | Android emulator/device or macOS with Xcode | Web-only checks |
| `owner` | Needs an owner decision, credential or approval to complete | Agent judgement |

Set `TRIPVENTORY_CAPS` (comma list, for example `web,vision,render`) in a launcher to hide tickets the
current agent cannot complete. The Mac launcher defaults to no extra capabilities unless you set them.
On the text-only GLM-5.3 route it removes `vision` even if inherited from a shared shell, before both
selection and claim. `render` alone lets the agent retrieve images, not review them. For visual work
choose a route that can actually inspect images; the launcher never silently switches models.
Direct calls with the variable unset keep legacy behavior and print the needs for manual checking.
Claim validation reads the profile guide and backlog from the same pinned revision.

## Profiles

Prices are list USD per million input/output tokens, from third-party summaries read on 2026-12-19 (see
Sources). They change often: verify before large batches. Flat-rate subscriptions (OpenCode Go, ChatGPT,
Claude plans) make marginal cost near zero until limits are hit; prefer them for long agentic runs.

<!-- profiles:start -->
| Profile | Use for | Primary | Effort | Economical alternative | Stronger fallback |
|---|---|---|---|---|---|
| mech | Low: fully specified edits, docs, fixtures, data plumbing, script fixes | GLM-5.3 | medium | GPT-6 Luna · medium | Gemini 4 Hydrogen · medium |
| code | Med: features inside pinned contracts (backend, shared, Compose logic) | GLM-5.3 | high | Gemini 4 Hydrogen · medium | GPT-6.2 Sol · medium |
| ui | Med: Compose UI changes judged on real screenshots | Gemini 4 Hydrogen | medium | Claude Sonnet 5.5 · medium | Claude Opus 5.5 · high |
| design | High: new or unresolved visual design, destination redesigns, art direction | Claude Opus 5.5 | high | Claude Sonnet 5.5 · high | Claude Fable 5.2 · high |
| arch | High: cross-module contracts, schema with semantic risk, algorithms, concurrency | GPT-6.2 Sol | medium | GLM-5.3 · high | Claude Opus 5.5 · high |
| secure | High: auth, privacy, share tokens, deletion, abuse limits, live location | GPT-6.2 Sol | high | (none: do not economise) | Claude Opus 5.5 · xhigh |
| research | Sourced facts and editorial ratings (needs `web`) | Claude Sonnet 5.5 | medium | GLM-5.3 · high | Claude Opus 5.5 · high |
| art | Original SVG place art against the golden set (needs `vision`, `render`) | Claude Sonnet 5.5 | high | Gemini 4 Hydrogen · high | Claude Opus 5.5 · high |
| ops | CI, workflows, infrastructure-as-code, release scripts | GLM-5.3 | high | GPT-6 Luna · high | GPT-6.2 Sol · medium |
| review | Independent review; pick a different model family from the implementer | GPT-6.2 Sol | medium | Gemini 4 Hydrogen · medium | Claude Opus 5.5 · high |
<!-- profiles:end -->

### Why these defaults

- **GLM-5.3** is the owner's current `/next med` model through OpenCode Go (flat rate) and has the most
  history in this repository (13 recorded claims). Treat it as text-only: never give it `vision` work
  unless the client demonstrably accepts images.
- **GPT-6.2 Sol** is the owner's current `/next high` model. Use `medium`; `high` costs roughly twice as
  much in reasoning tokens with little gain on well-specified tickets. Keep `high` for security work.
- **Gemini 4 Hydrogen** is the cheapest multimodal coding model in the set, so it is the default for UI
  tickets that must inspect screenshots.
- **Claude Opus 5.5** is reserved for premium design judgement, signature art direction and as the
  fallback after a failed cheaper attempt. **Fable 5.2** only resolves an open design direction.
- **Haiku 5.5 / GPT-6 Luna** suit trivial mechanical edits but are untested here; use them only as the
  economical alternative and escalate on the first rejected review.

### Effort vocabulary by family

| Family | Supported values (use exactly) | Default |
|---|---|---|
| Claude 5.x (Opus, Sonnet, Fable) | `low`, `medium`, `high`, `xhigh`, `max` | client default |
| GPT-6.x (Sol, Astra) | `low`, `medium`, `high`, `xhigh` (`none` is rejected by Sol) | `medium` |
| Gemini 4 (Hydrogen, Neon, Carbon) | client thinking level if exposed; otherwise default | client default |
| GLM-5.x via Codex/OpenCode | `medium`, `high` as mapped by the launcher | `medium` |
| Grok 4.7 | `low`, `medium`, `high`, `xhigh` | `high` (token-hungry; not a default here) |
| Haiku 5.5, GPT-6 Luna | default (no effort control assumed) | default |

### Cost per accepted PR, not per token

- Escalate one step (profile primary → stronger fallback) after **one** rejected review or failed CI
  root-cause attempt on the same ticket. Do not retry the same cheap model a third time.
- Downgrade a profile only with evidence: two consecutive accepted PRs of the same ticket kind on the
  economical alternative without review fixes.
- A `High` tier does not require the strongest model; the tier reflects risk, the profile reflects the
  cheapest reliable executor for that risk.
- Record the actual model and effort in the claim metadata. The repository has no reliable success-rate
  data yet; do not quote invented rates. Revisit this table after about 30 recorded claims.

### Reference prices (USD per 1M tokens, input / output, standard API)

| Model | Price | Note |
|---|---|---|
| Claude Haiku 5.5 | 0.10 / 0.50 | prompts up to 100K tokens |
| GPT-6 Luna | 0.10 / 0.50 | included in OpenCode Go |
| GLM-5.3 | 1.40 / 4.40 | included in OpenCode Go (USD 10/month) |
| Gemini 4 Hydrogen | 1.50 / 7.50 | free API tier reported |
| GPT-6.2 Sol | 2 / 10 | reasoning billed as output |
| Claude Sonnet 5.5 | 2 / 10 | |
| Grok 4.7 | 2 / 6 | high token use per task reported |
| Gemini 4 Neon | 3 / 15 | |
| Gemini 4 Carbon | 4 / 20 | price raised on 2026-12-01 |
| Claude Opus 5.5 | 4 / 20 | |
| GPT-6.2 Astra | 8 / 40 | not used by any profile |
| Claude Fable 5.2 | not confirmed | Fable 5.1 listed at 10 / 50 |

### Sources (read 2026-12-19; third-party unless stated)

- Anthropic pricing documentation and summaries: <https://platform.claude.com/docs/en/about-claude/pricing>, <https://www.morphllm.com/anthropic-claude-api-pricing>
- GPT-6.2 Sol/Astra: <https://www.eesel.ai/blog/gpt-6-2-sol-pricing>, <https://emergent.sh/learn/gpt-6-2-astra-pricing>, <https://www.layer3labs.io/guides/gpt-6-2-pricing>
- GPT-6 Luna: <https://apidog.com/blog/gpt-6-luna-high-volume-api-workloads/>, <https://getdeploying.com/llms/gpt-6-luna>
- Gemini 4 family: <https://cloudinsight.cc/en/blog/gemini-4-carbon-neon-hydrogen-guide>, <https://vercel.com/i/which-gemini-4-model-should-you-build-with>
- GLM-5.3: <https://openrouter.ai/z-ai/glm-5.3>, <https://emergent.sh/learn/glm-5-3-pricing>
- Grok 4.7: <https://docs.x.ai/docs/models/grok-4.7>, <https://www.eesel.ai/blog/grok-4-7-pricing>
- OpenCode Go plan contents: <https://opencode.ai/console/go>, <https://www.bitdoze.com/opencode-go-plan/>
