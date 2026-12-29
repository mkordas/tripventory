# Model, effort and capability guide

Execution guidance, not an architectural dependency. Tiers (`low`/`med`/`high`) stay the dispatch
mechanism; profiles recommend a model and effort. Update the two tables when prices, models or capabilities
change; every ticket picks up the change through its `Run:` profile, so no ticket edits are needed.
`scripts/backlog-item.sh --doctor` validates both tables in CI. A client declares the models it can launch now.
Selection ranks eligible choices per ticket and skips work outside that pool.
The legacy Mac launcher policy pins GLM-5.3 for text-only LOW/MED and Gemini 4 Neon XHigh for HIGH (an explicitly enabled Google transport required). The owner-local Astra marker below changes only this Mac's routing.

## How a ticket names its run

```text
- **Run:** <profile> · Needs: <capability>, ... · Why: <one clause>
```

`scripts/backlog-item.sh --next` and direct lookup by `TV-xxx` expand the profile into the primary model
and effort, economical alternative and stronger fallback. `--ready` and `--wave` show the primary
recommendation in their compact inventory. `--doctor` rejects a
malformed `Run:` line, or one that hands the work to a model that cannot do it, and reports missing profiles
for remaining legacy tickets. Unprofiled tickets stay in the inventory and are still claimable explicitly after
checking their requirements; LOW explicit claims also need a known model and supported effort; automatic dispatch skips them. Existing reservations are unchanged. Add a profile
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

Numerical classification: LOW is mechanical implementation of a pinned algorithm with exact interfaces,
units, boundary/gap and tolerance rules plus deterministic expected vectors. MED is required when the
agent must choose sampling, interpolation, event-finding or discontinuity semantics or derive its
own numerical oracle within an accepted contract (e.g. moving-route sunlight and glare TV-1208).
HIGH remains for unresolved cross-module mathematical/physical contracts. Do not route ordinary
bounded LOW work away from GLM. Review numerical work using the dedicated checklist in AGENTS.md.

## Implementation versus review

Reserve `vision` for implementers who must make decisions by inspecting images: visual
direction, unresolved composition, original art or direct visual qualification. For pinned UI copy,
conditions, data/DTO wiring, existing components, deterministic layout or tests, use `mech` or
`code` when the contract and fixtures resolve the implementation. A non-vision implementer can
produce a draft and arrange normal CI captures. Keep every applicable screenshot, interaction,
accessibility and independent design verdict gate; a vision-capable reviewer inspects the actual
tested revision. Missing/failed evidence stays PENDING/FAIL; never mark an uninspected view passed or
Ready. `render` is separate and only required at selection when the implementation itself needs
a rendering path (CI may supply it); automatic downstream CI captures alone do not require local
render capability. With mixed Mac routes, render-only tickets use a compatible rendering route when
the base environment lacks render; explicit render capability does not imply vision. Privacy/security and source-evidence requirements are unchanged. Device and owner evidence needed only after useful implementation belong to the acceptance or release gate, not to dispatch.

## Capability vocabulary (`Needs:`)

Every agent is assumed to have repository access, file editing, a terminal and CI. List only these extra
prerequisites. An agent that lacks one must stop before claiming the ticket.

| Need | Meaning | Not satisfied by |
|---|---|---|
| `web` | Use live sources and cite the pages actually read; the ticket still determines whether discovery is needed | Memory, a cached dossier, guessed URLs or a client incapable of the ticket’s source work |
| `web-research` | Independently discover primary sources with live search, open their contents and extract verifiable evidence across relevant domains | Known-URL fetch only, a fixed domain allowlist that excludes relevant authorities, search snippets without the source page |
| `vision` | The **model** opens and judges PNG/JPEG screenshots or renders | Reading test names, alt text, hashes, or a text-only model whose client can download images |
| `render` | The **environment** can produce current rendered UI: `scripts/screenshots.sh <PR>`, a CI capture or a running demo | A passing CI job or an old PR's images |
| `docker` | Local Docker for Testcontainers/PostGIS | CI-only verification (then use CI and say so) |
| `device` | Native device/emulator/Xcode access indispensable before any meaningful work can begin | Web-only checks for native evidence; CI native checks need not be local |
| `owner` | An owner decision, credential or participation needed **before meaningful agent work can proceed** | Agent judgement or a later review of an agent-produced proposal |

A proposal, implementation, calibration, audit or draft that can be prepared without an owner decision or local device must not require `owner` or `device` for dispatch. Start the independent work, obtain native CI evidence where appropriate, and ask for the smallest concrete missing input when actually needed. Record later owner approval, account authorization or actual hardware evidence explicitly in acceptance or a separate release/qualification gate. Pure field/credential-dependent work with no useful independent preparation may retain the hard need. Do not waive evidence, change protected versions/identities/policies, publish, spend, or access credentials without authorization. Keep partial work draft and incomplete when its own acceptance is still blocked; a complete preparation ticket can merge with its separate release gate pending.

`render` is screenshot **generation**; `vision` is visual **inspection**. A CI or registry ticket that only
produces captures needs `render`. Any ticket whose acceptance depends on judging pixels (layout, hierarchy,
art, overflow at 200 % text) needs `vision`, which a model either has or lacks. A text-only model can never
satisfy `vision`, so the doctor rejects a profile or ticket that would hand vision work to one.

### Declaring an agent

- `web-research` includes `web`, not the other way round. Declare it only after the actual model and client,
  without supplied URLs, have found and opened official sources for representative in-scope entries.
  For airport shards, verify a fact for each of three airports across distinct operator domains. Record the URLs, checked facts and date in the PR evidence.
  If the runtime cannot discover or inspect adequate official sources, do not claim. Never infer this capability
  from a model name, a tool listing, `curl` to a known URL or one reachable host. No source access means unknown.

- `TRIPVENTORY_CAPS`: `none` or a comma list from the vocabulary (for example `web,vision,render`).
  Any other value (unknown names, empty entries, duplicates) is rejected with exit 2, including during
  `--claim` and `--claim-direct`. Direct calls with the variable unset keep legacy behavior and print the
  needs for a manual check. GLM-5.3 is never eligible for a ticket whose effective needs include `vision`, `web` or `web-research`, even with a declared capability or an economical profile slot. The Mac route strips all three from its text-only capability declaration. Exact known public links can still be fetched for otherwise eligible implementation; they do not authorize a research ticket.
- `TRIPVENTORY_MODELS`: comma list of the Claim IDs the agent can launch. Selection then returns only tickets
  with an eligible fresh slot in that pool. `vision` together with only text-only
  models is rejected, and so is a `TRIPVENTORY_CLAIM_MODEL` outside the list.
- An invalid or missing profile or model table blocks automatic dispatch (exit 2) and claims (exit 4) until it
  is fixed. Claim validation reads the guide and backlog from the same pinned revision.
- **Fixed effort:** `TRIPVENTORY_FIXED_EFFORT` optionally constrains dispatch and claim to the actual session effort.
  Invalid or unsupported declarations fail closed. Use `fixed` only for a model whose client has no effort selector.
  `TRIPVENTORY_FIXED_EFFORT_MODEL` scopes the fixed effort to one declared Claim ID; other routes keep their recommendation.
  Fresh local LOW fixes GLM-5.3 at Medium; MED fixes it at High; HIGH fixes Neon at XHigh. Jobs requiring more than the fixed effort are skipped. Already pinned sessions remain unchanged.
  Use `code-low` only for fully specified bounded work, not security-sensitive or ambiguous work. A planned LOW ticket must not recommend GLM solely at High or above: use a genuinely bounded Medium profile (including `mech` or named-source `verify`) or classify it MED; retain specialized visual, research and security gates. The doctor rejects this routing mismatch.
- **Claim gate.** `--claim` and `--claim-direct` of a ticket with a `Run:` line need `TRIPVENTORY_CLAIM_MODEL`
  and `TRIPVENTORY_CLAIM_REASONING_EFFORT`, plus `TRIPVENTORY_CAPS` covering every effective need. The claim
  is refused (exit 4, nothing written) when:
  - a declaration is missing;
  - the executor is unavailable or outside the eligible fresh slots;
  - the effort is unsupported by the model or below the recommended effort;
  - the model lacks `vision` for a vision ticket, is GLM with any effective vision/web/research need, is Helium on HIGH, or is retired Carbon.

  Unset is never read as "can do everything". Tickets without `Run:` keep explicit legacy claims, with a known model and supported effort required for LOW.

## Models

Prices are list USD per million input/output tokens, read on 2026-12-20 (see Sources). They change often:
verify before large batches. Flat-rate subscriptions (OpenCode Go, ChatGPT, Claude plans) make marginal cost
near zero until limits are hit; prefer them for long agentic runs. `Vision` records whether the model accepts
and reasons over images; `no` also covers "not confirmed", so unconfirmed models never receive vision work.

<!-- models:start -->
| Model | Claim ID | Vision | Efforts | Price in/out | Notes |
|---|---|---|---|---|---|
| Claude Haiku 5.5 | `claude-haiku-5-5` | yes | low, medium, high, xhigh, max | 0.10 / 0.50 | prompts up to 100K tokens (0.50 / 2.50 beyond) |
| GPT-6 Luna | `gpt-6-luna` | yes | medium, high | 0.10 / 0.50 | included in OpenCode Go; weak vision ranking |
| GLM-5.3 | `glm-5.3` | no | medium, high | 1.40 / 4.40 | text-only; included in OpenCode Go (USD 10/month); owner's `med` launcher |
| Gemini 4 Hydrogen | `gemini-4-hydrogen` | yes | low, medium, high, xhigh | 1.50 / 7.50 | Legacy/explicit availability fallback only; no new default route |
| GPT-6.2 Sol | `gpt-6.2-sol` | yes | low, medium, high, xhigh, max | 2 / 10 | ChatGPT plan through Codex; owner's `high` launcher |
| Claude Sonnet | `claude-sonnet` | yes | low, medium, high, xhigh, max | 2 / 10 | any current Sonnet release: declare `claude-sonnet`; API default effort is high |
| Grok 4.7 | `grok-4.7` | yes | low, medium, high, xhigh | 2 / 6 | API image input confirmed; Build vision not assumed; Plus fixed medium |
| Gemini 4 Neon | `gemini-4-neon` | yes | low, medium, high, xhigh | 3 / 15 | premium visual and reasoning route |
| Claude Opus 5.6 | `claude-opus-5-6` | yes | low, medium, high, xhigh, max | 4 / 20 | Anthropic release 2026-12-21; named version |
| Claude Opus 5.5 | `claude-opus-5-5` | yes | low, medium, high, xhigh, max | 4 / 20 | API default effort is medium |
| GPT-6.3 Astra | `gpt-6.3-astra` | yes | low, medium, high, xhigh, max | 8 / 40 | 16 / 60 above 272K input; same price as 6.2 Astra |
| GPT-6.2 Astra | `gpt-6.2-astra` | yes | low, medium, high, xhigh, max | 8 / 40 | superseded by GPT-6.3 Astra at the same price |
| Claude Fable 5.2 | `claude-fable-5-2` | yes | low, medium, high, xhigh, max | 8 / 40 | most capable widely released Claude |
| Muse Ember 1.1 | `muse-ember-1.1` | yes | minimal, low, medium, high, xhigh, max | 0.07 / 0.35 | Grok Build third-party; promotional free period ended Dec 15 |
| Composer 2.5 | `composer-2.5` | yes | fixed | 0.50 / 2.50 | Grok Build standard, no effort selector; Fast costs 3 / 15 |
| Gemini 3.8 Flash | `gemini-3.8-flash` | yes | low, medium, high | 0.75 / 3.75 | Grok Build third-party; Antigravity enterprise |
| GPT-6.1 Terra | `gpt-6.1-terra` | yes | none, low, medium, high, xhigh, max | 1 / 5 | ChatGPT/Codex availability varies; screenshots and bounded fixes |
| Gemini Helium | `gemini-helium` | yes | low, medium, high, xhigh | 1.50 / 7.50 | Antigravity all plans; OpenCode Google AI plan; source research requires a working search tool |
| GPT-6 Sol | `gpt-6-sol` | yes | none, low, medium, high, xhigh, max | 2 / 10 | earlier Sol, only where still offered |
| GPT-6.1 Sol | `gpt-6.1-sol` | yes | low, medium, high, xhigh, max | 2 / 10 | ChatGPT/Codex where offered |
| Grok 4.5 | `grok-4.5` | no | low, medium, high | 2 / 6 | Grok Build included; use 4.7 if available |
| Grok 4.6 | `grok-4.6` | no | low, medium, high, xhigh | 2 / 6 | Grok Build included; use 4.7 if available |
| Gemini 4 Argon | `gemini-4-argon` | yes | minimal, low, medium, high | 4 / 20 | Grok Build paid third-party; Antigravity enterprise |
| Muse Wonder | `muse-wonder-1.0` | yes | minimal, low, medium, high, xhigh, max | 4 / 20 | Grok Build third-party frontier |
| GPT-6 Astra | `gpt-6-astra` | yes | low, medium, high, xhigh, max | 10 / 50 | older Astra; use 6.3 if offered |
<!-- models:end -->

## Profiles

`Requires` lists needs every model in the row must meet and every ticket of the profile inherits.
Economical alternatives may be separated by semicolons; tier, capability and effort rules apply to each choice.

<!-- profiles:start -->
| Profile | Use for | Requires | Primary | Effort | Economical alternatives | Stronger fallback |
|---|---|---|---|---|---|---|
| mech | Low: fully specified text edits: docs, data plumbing, scripts, fixtures; no visual judgement | — | GLM-5.3 | medium | GPT-6 Luna · medium; Claude Haiku 5.5 · medium; Muse Ember 1.1 · medium; Composer 2.5 · fixed; Gemini 3.8 Flash · medium; GPT-6.1 Terra · medium; Gemini Helium · high; Grok 4.7 · medium; Grok 4.6 · medium; Grok 4.5 · medium; Claude Sonnet · low; GPT-6.1 Sol · low; GPT-6 Sol · low | GPT-6.2 Sol · medium |
| ui-lite | Low or Med: fully specified UI edits (copy, registry views, spacing) accepted by inspecting screenshots | vision, render | Gemini Helium | high | Claude Haiku 5.5 · high; Muse Ember 1.1 · high; Composer 2.5 · fixed; Gemini 3.8 Flash · high; GPT-6.1 Terra · medium; GPT-6 Luna · high; GPT-6.2 Sol · low; Gemini 4 Neon · low; Claude Opus 5.6 · medium; Grok 4.7 · medium | Claude Sonnet · medium |
| code-low | Low: explicitly pinned mechanical extraction or small implementation with no unresolved decisions; acceptance proven by named tests | — | GLM-5.3 | medium | GPT-6 Luna · medium; Claude Haiku 5.5 · medium; Gemini Helium · high; Claude Sonnet · medium; Grok 4.7 · medium | GPT-6.2 Sol · medium |
| code | Med: code inside pinned contracts (backend, shared, Compose logic, scripts) without visual acceptance | — | GLM-5.3 | high | GPT-6 Luna · high; Claude Haiku 5.5 · high; Composer 2.5 · fixed; Muse Ember 1.1 · high; Gemini 3.8 Flash · high; GPT-6.1 Terra · high; Gemini Helium · high; Grok 4.7 · medium; Grok 4.6 · medium; Grok 4.5 · medium; Claude Sonnet · medium; GPT-6.1 Sol · medium; GPT-6 Sol · medium; Gemini 4 Neon · medium; Claude Opus 5.6 · medium | GPT-6.2 Sol · medium |
| ui | Med: Compose UI against a pinned design reference, judged on screenshots | vision, render | Claude Sonnet | medium | Gemini Helium · high; GPT-6.1 Terra · high; Composer 2.5 · fixed; GPT-6.2 Sol · medium; GPT-6.1 Sol · medium; GPT-6 Sol · high; Gemini 4 Neon · medium; Claude Opus 5.6 · medium; Grok 4.7 · medium; GPT-6.3 Astra · medium | Claude Opus 5.5 · high |
| design | High: unresolved visual direction, signature screens, art direction | vision, render | Claude Opus 5.5 | high | Claude Sonnet · high; Gemini 4 Neon · high; Gemini 4 Argon · high; GPT-6.2 Sol · high; GPT-6.3 Astra · medium; GPT-6.2 Astra · medium; GPT-6 Astra · high; Muse Wonder · high; Claude Opus 5.6 · high; Grok 4.7 · high | Claude Fable 5.2 · high |
| arch | High: cross-module semantics still to decide, concurrency, algorithms without a pinned contract | — | GPT-6.2 Sol | medium | Gemini 4 Neon · high; Gemini 4 Argon · high; Claude Sonnet · high; Grok 4.7 · high; Grok 4.6 · high; GPT-6.1 Sol · high; GPT-6 Sol · high; Claude Opus 5.5 · high; GPT-6.2 Astra · medium; GPT-6 Astra · high; Claude Fable 5.2 · high; Muse Wonder · high; GPT-6.3 Astra · medium | Claude Opus 5.6 · high |
| secure | Med or High: auth, privacy, share tokens, deletion, abuse limits, location requiring unresolved security judgement or especially sensitive changes | — | GPT-6.2 Sol | high | Claude Opus 5.5 · medium; GPT-6.2 Astra · high; GPT-6 Astra · high; Claude Fable 5.2 · high; Claude Opus 5.6 · medium; Gemini 4 Neon · xhigh; GPT-6.3 Astra · medium | — |
| secure-pinned | Med: owner-approved normative security/privacy contract, fixed data boundaries and explicit adversarial acceptance (TV-717, TV-833, TV-1050) | — | Gemini 4 Neon | medium | GPT-6.2 Sol · high; Claude Opus 5.5 · medium; GPT-6.2 Astra · high; GPT-6 Astra · high; Claude Fable 5.2 · high; Claude Opus 5.6 · medium; GPT-6.3 Astra · medium | — |
| research | Any tier: sourced editorial judgement (guidance, not place ratings); HIGH requires an eligible stronger model | web | Gemini Helium | medium | Claude Sonnet · medium; GPT-6.1 Terra · high; Gemini 4 Neon · medium; GPT-6.2 Sol · medium; GPT-6.1 Sol · medium; GPT-6 Sol · high; Grok 4.7 · medium; Grok 4.6 · high; Claude Opus 5.6 · medium | Claude Opus 5.5 · high |
| place-rating | Med or High: attraction/airport scores and calibration. MED attraction exceptions below | web-research, vision | Gemini 4 Neon | high | Claude Sonnet · high; Grok 4.7 · medium; GPT-6.2 Sol · high; Gemini 4 Argon · high; Gemini 3.8 Flash · high; Claude Opus 5.6 · high; Claude Opus 5.5 · high; GPT-6.3 Astra · high; GPT-6 Astra · max; GPT-6.1 Sol · max | Claude Fable 5.2 · high |
| verify | Low: look up one listed fact per record in a named primary source, or record it as unknown; no editorial judgement | web | Gemini Helium | medium | GPT-6 Luna · high; Claude Haiku 5.5 · high; Muse Ember 1.1 · high; Gemini 3.8 Flash · high; GPT-6.1 Terra · medium; Grok 4.7 · medium; Grok 4.6 · medium; Grok 4.5 · medium | Claude Sonnet · medium |
| source-research | Any tier: discover and verify official sources across unrelated sites; no editorial scoring; HIGH requires an eligible stronger model | web-research | Gemini Helium | medium | GPT-6 Luna · high; Claude Sonnet · medium; Gemini 4 Neon · medium; Claude Opus 5.6 · medium; Grok 4.7 · medium; GPT-6 Astra · max; GPT-6.1 Sol · max; Grok 4.5 · high | Claude Opus 5.5 · high |
| art | Original SVG place art against the golden set | vision, render | Claude Sonnet | medium | Gemini Helium · high; GPT-6.1 Terra · high; Gemini 4 Neon · high; GPT-6.2 Sol · high; GPT-6.3 Astra · medium; GPT-6.2 Astra · medium; Claude Fable 5.2 · high; Muse Wonder · high; Claude Opus 5.6 · medium; Grok 4.7 · high | Claude Opus 5.5 · high |
| ops | Med: CI, workflows, release scripts, screenshot generation without judging images | — | GLM-5.3 | high | GPT-6 Luna · high; Claude Haiku 5.5 · high; Composer 2.5 · fixed; Muse Ember 1.1 · high; Gemini 3.8 Flash · high; Gemini Helium · high; GPT-6.1 Terra · high; Grok 4.7 · medium; Grok 4.6 · medium; Grok 4.5 · medium; Claude Sonnet · medium; GPT-6.1 Sol · medium; GPT-6 Sol · medium; Gemini 4 Neon · medium; Claude Opus 5.6 · medium | GPT-6.2 Sol · medium |
| review | Review, UI included; see AGENTS.md Independent review | vision | GPT-6.2 Sol | medium | Gemini 4 Neon · medium; Gemini 4 Argon · high; Claude Sonnet · high; GPT-6.1 Terra · high; GPT-6.1 Sol · high; GPT-6 Sol · high; GPT-6.3 Astra · medium; GPT-6.2 Astra · medium; GPT-6 Astra · high; Claude Fable 5.2 · high; Muse Wonder · high; Claude Opus 5.6 · high; Grok 4.7 · high | Claude Opus 5.5 · high |
<!-- profiles:end -->

### Place rating quality gate

**TV-1271–TV-1287** use the normal fresh alternatives for their profiles.
TV-1286 verifies sources only. All other tickets require vision as well as web-research.
Astra 6.3 Medium remains eligible even on TV-1285 and TV-1287. The opt-in
native Astra launcher keeps its exact Medium route and OAuth proof for this wave.
Portable clients may use the other listed models with real discovery and opened sources.
Preserve existing assignments, independent review and calibration.

**Web search evidence.** [Search Arena](https://arena.ai/leaderboard/chat/search)
on 2026-11-20 (45 models, 1,525,100 votes) measures user preference for search answers.
Use its top third as the cutoff for adding alternatives supported by this catalogue.
GPT-6 Astra Max (#8, 1231) and GPT-6.1 Sol Max (#10, 1230) qualify at Max.
Opus 5.5 Medium (#15, 1214) can take MED ratings at Medium, with High for HIGH.
Sonnet 4.6 Search (#13, 1220) is covered by the Sonnet route. Grok 4.5 (#14,
1216) is text-only here, so use High for source discovery only (our effort choice).
Do not transfer scores to other releases or infer image quality or factual accuracy.
Existing profile alternatives retain their separate project qualifications.

Place rating and re-calibration are not mechanical data entry. GLM is never eligible for assigning,
revising, calibrating or signing off editorial place ratings, including an explicit model override.
Use `place-rating` for rating lanes (`data/ratings/attractions-*`, `data/ratings/airports-*`,
`data/sight-scores/reseed-*`); each needs real source discovery and image understanding.
For MED attraction batches and sight reseeds, prefer Neon Medium, then Sonnet Medium.
Grok 4.7 Medium is also eligible when the executor has verified both live source discovery
and image inspection. Declare only tested capabilities. Grok 4.5 remains source-only.
These are task-specific recommendations. Retain independent calibration and review.
For airport, mixed airport/attraction and HIGH ratings, Neon and Sonnet retain High
and Grok is ineligible. Explicit higher effort remains binding.
Helium, Hydrogen and retired Carbon must not own rating claims; Helium can gather bounded facts for a qualified reviewer.
Use Opus 5.6 high or Astra 6.3 high for difficult calibration and independent adversarial review.
Helium remains eligible for lower-effort fact gathering using `source-research`.
GPT-6 Luna High can also discover and verify official sources on LOW and MED with working `web-research`. This excludes editorial scoring and HIGH work.
Preserve cheap mechanical validation and already-approved row publication.
Claims using a model below this explicit allowlist fail closed; an unavailable premium model means
wait for a qualified worker, not silent fallback to GLM. No benchmark specifically validates place
ratings: use the same blinded anchor sample and independent global calibration to evaluate models.

### Why these defaults

- Preserve the existing primary and escalation slots; broad alternatives are conservative initial
  recommendations, not measured parity. Cheap, bounded execution: Luna, Haiku, Ember, Composer,
  Helium, Terra and Flash. Use high effort on bounded coding when specified.
- Grok Build's included Grok models qualify for text work; 4.7 is preferred over 4.5/4.6.
  The API confirms 4.7 image input, but the Build model card does not confirm actual screenshot
  inspection. Only declare vision when this executor can inspect images and require render separately. GLM-5.3 remains text-only.
- Sol, Sonnet and Neon cover architecture, complex UI and review as appropriate (see AGENTS.md Independent review).
  Prefer economical slots when choosing from a pool. A user-selected model can spend included
  quota on cheaper work, including a two-tier drop. The cost thresholds in `scripts/backlog-item.sh`
  control ranking and `COST_WARNING`. Show the warning once and proceed without confirmation.
  LOW must not use the secure or secure-pinned profile; re-tier security work rather than lowering the required model or weakening verification. TV-1050 has a fixed pure eligibility contract and uses MED secure-pinned; consent persistence, transactional outbox and automatic location-sharing effects retain MED secure. GPT-6.3 Astra and Claude Opus 5.5 and 5.6 can start either security profile at Medium or above. Neon Medium is approved for the pinned MED profile; Neon XHigh is an approved stronger alternative for unresolved security work. No secure primary or evidence gate is weakened. Require a separate risk-based security/privacy review of the exact PR head and adversarial tests before readiness, preferably independently. Escalate unresolved security policy or material correctness risk rather than guessing; follow AGENTS.md review modes.
- The owner already has GLM via OpenCode Go; don't remove that route. Existing primary changes require
  the outcome evidence rule below. Superseded, niche/API-only models and unidentifiable automatic
  routers are not new routes: use the actual named model shown by the client.

### Choosing an effort

Judge the unresolved decisions separately from the cost of a mistake. Reusing an existing
migration with a specified identity and conflict rule may need little design work. A different
surviving identity or a new conflict rule can still require architectural judgement. Preserve
the migration tests, evidence and independent review in either case.

Opus 5.5, Opus 5.6 and Astra 6.3 can also start ordinary LOW and MED work.
For example, `/next medium` on Opus High and `/next low` on Astra Medium warn and continue.
Honor higher profile floors, exact rating slots and specialist restrictions.
For HIGH `ui`, `art` and `design`, prefer eligible Opus choices after any ticket override.
If they are unavailable, continue through the remaining choices in profile order.
Medium effort on Opus 5.6 is valid for HIGH work where the profile permits it.
GPT-6.3 Astra Medium can take `arch`. Sonnet Medium can take MED art.
Haiku is LOW only. Luna cannot take HIGH. Grok 4.7 requires High or above on HIGH.
Security, rating, vision and research gates remain binding.
These alternatives leave primary recommendations and existing claim provenance unchanged.

### Client cost and availability

Availability is account- and plan-dependent; declare only models actually accessible in the selected client.
ChatGPT/Codex: Luna, Terra, Sol and Astra (current or still available named versions).
Sonnet 5.5 and 5.6 share the `claude-sonnet` Claim ID. Antigravity can supply
`claude-sonnet-5.5` or `claude-sonnet-5-6` with either version separator.
On HIGH, Opus 5.5 and 5.6 are both fresh alternatives across profiles,
including escalation-only entries in the table. Use the actual version at
the profile floor or above (at least Medium) and satisfy all required capabilities.

Claude Code: Haiku, Sonnet, Opus, Fable. Antigravity: Helium on all plans; Neon and Claude on eligible plans. Hydrogen is a legacy fallback, and Carbon is retired from fresh claims. Grok Build: prefer Composer and Grok's included pool; third-party models
consume prepaid credits at list rates even with a subscription. Ember's free promotion has ended.
Use standard speed, avoid Fast/Max context/paid overage unless explicitly authorized; no automatic paid
model switches. A profile alternative may be more expensive at API list price but cheaper within an
already-authorized subscription. Model eligibility is not spending authorization.

Orchestrator/Auto are not model IDs. In Antigravity Orchestrator record the actual configured planner
(model responsible for plan and final review) and its actual effort, disclose the configured executor
in the PR. The planner owns unresolved judgement and verification; the executor only follows its pinned
plan. Record in-session review as a self-review pass per AGENTS.md Independent review, and never invent unknown model provenance. For security
work, use an explicitly eligible model for implementation as well as planning.
Only declare vision if this session can actually inspect images. For Grok Build plans fixed at Medium,
declare that effort before selecting; Composer has no adjustable effort and uses `fixed` (not
`none`, which would misleadingly imply no reasoning).

### Launchers and `/next`

For a read-only check from a full checkout, use the actual client model, effort and capabilities.
For example, to plan text-only LOW work on Luna High without creating a reservation:

```bash
TRIPVENTORY_MODELS=gpt-6-luna TRIPVENTORY_FIXED_EFFORT=high TRIPVENTORY_CAPS=none \
  bash scripts/next-workflow.sh plan low
```

If this finds work while a local wrapper rejects every LOW ticket, compare the pinned revision,
capabilities and wrapper filters. Preserve the dispatcher’s eligible LOW slots. A filter intended
for place ratings must not remove ordinary LOW profiles. The idle summary covers unclaimed
PLANNED work. Use `bash scripts/backlog-item.sh --explain-tier low` for reservation and recovery details.

For an interactive model picker, declare only the selected executor. No quota confirmation is needed.
Automatic selection ranks fully recommended work first, then economical fit, then existing sprint,
priority and dependency order. A ticket override is the first choice. Otherwise the profile primary
and eligible peers in `scripts/backlog-item.sh` share first place. For HIGH UI and art direction,
Opus and Astra 6.3 share that place. An eligible alternative can start immediately.
`FIT_WARNING` identifies that alternative. `RECOMMENDED` reports runnable counts for this session
and overlapping recommendations per model across ready tickets before checking client capabilities,
quotas or effort. These counts can suggest a different tool even when the current session has no work. Named tickets stay pinned.

A launcher exports `TRIPVENTORY_MODELS` (and, when known, `TRIPVENTORY_CAPS`). By default the Mac launcher exports the
base model pinned to the requested tier, plus separately authorized visual and research routes. Selection then returns only tickets whose Run line names the routed model
in an eligible fresh slot. The launcher takes the effort from that slot with
`TRIPVENTORY_MODELS=<id> scripts/backlog-item.sh --run-model TV-xxx` (prints `<model> <effort>`), refuses a
ticket without an eligible configured executor, and records the same model and effort in the claim. For ordinary work, prefer economical options before premium alternatives.
Keep explicit overrides, specialist security and rating rules, and effort floors intact.

For an operator with a verified Google AI Ultra OpenCode login, enable the owner-owned regular file
`~/Library/Application Support/Tripventory CLI/google-ai-ultra.enabled`.
Install OpenCode and authenticate the subscription before enabling it. Alternatively, with the
owner's explicit approval for metered Gemini API usage, connect the official OpenCode **Gemini API key**
provider using OpenCode's authentication UI. Enable the separate owner-only marker containing exactly
`google`:

```bash
umask 077
printf 'google\n' > "$HOME/Library/Application Support/Tripventory CLI/gemini-api.enabled"
chmod 600 "$HOME/Library/Application Support/Tripventory CLI/gemini-api.enabled"
tripventory /check
```

The marker must be an owner-owned regular file (mode 600, never a symlink); it takes precedence over
the Ultra marker. Remove it to return explicitly to Ultra. No automatic fallback or inference probe
is performed. The API provider is `google/<model>`; Ultra is `google-ai-plan/<model>`. `/check`
verifies authentication and the exact catalogue, not paid project balance or available token quota.
The launcher never handles, writes, logs or transmits an API key itself. Both modes preserve the
same model, reasoning effort and capability routes. Fresh HIGH requires one authorized Google mode;
no fallback to GPT, Carbon or GLM when disabled. The Mac routes are:

| Tier | Text implementation | Vision / UI | Public-source research |
|---|---|---|---|
| LOW | GLM Medium | Helium High | Helium Medium |
| MED | GLM High | Helium High for `ui-lite`; Neon Medium or profile floor for complex UI and pinned security; Neon XHigh for open security | Helium Medium or profile floor; Neon Medium for attraction ratings, High for airports |
| HIGH | Neon XHigh | Neon XHigh | Neon XHigh |

**Go-only quota override on Mac.** Use the same private file as the Astra policy below.
Choose one line. The file is read as data on each invocation.

| Content | Available OpenCode Go models |
|---|---|
| `go:gpt-6-luna` | Luna only |
| `go:glm-5.3` | GLM only |
| `go:gpt-6-luna,glm-5.3` | Both, preferring cheaper Luna on equal fits |

Go-only mode disables Google even when its markers exist. It uses text routes at Medium for LOW
and High for MED. HIGH, visual judgement and source discovery are unavailable in this mode.
Declare only models available on your subscription. The launcher checks the Go profile and key,
not the live subscription balance. Use `TRIPVENTORY_UNAVAILABLE_MODELS` for temporary exclusions.
Restore the previous file or remove the override to return to the default routes. A resume
requires the recorded model to remain allowed. Changing the file never transfers a reservation.

**Owner-local Astra policy.** To switch this Mac only, create the owner-owned regular mode-600 file
`~/Library/Application Support/Tripventory CLI/local-model-policy` containing exactly `astra`.
This explicitly disables GLM and Gemini MED/HIGH locally; the existing Google transport markers
still authorize Helium on LOW. The model/effort eligibility for GPT-6.3 Astra MED is shared with direct cloud clients.
The dispatcher adds MED-only economical Astra slots for pinned mechanical/code/ops (Low), and UI,
source research and research (Medium). Visual/render requirements and stronger cross-client complexity
raise the MED minimum to Medium. Astra 6.3 Medium is also eligible for MED `secure` and `secure-pinned` tickets.
An explicit same-model higher floor remains binding.

| Tier | Model | Effort |
|---|---|---|
| LOW | Gemini Helium | Medium for research-only, High for development |
| MED | GPT-6.3 Astra | Low for pinned code/ops/mechanical work; Medium for all UX/UI (including UI-lite), art, review, known-source research, security and explicit higher-effort complexity signals |
| HIGH | GPT-6 Astra | High, only where the profile recommends it |

Native Astra uses authenticated ChatGPT, not API keys. The installed bundled model catalog must confirm the
exact model ID, selected reasoning effort and text/image support, without inference. It supports reviewed
CI screenshots and known public URLs. Native built-in live search remains disabled. Native `web-research`
is separately opted in through authenticated Exa OAuth below; missing auth, unsupported trace
or failed source proof leaves discovery tickets unclaimed locally on MED/HIGH. No fake capability,
anonymous provider fallback or copied API key.
The dedicated LOW Helium Exa proof is unchanged. Michał explicitly approved GPT-6.3 Astra Medium
for MED place ratings in both local and direct clients; full vision + web-research, calibration evidence and independent
review remain mandatory. No GLM or Helium rating owner. Other models' rating floors and any explicit higher effort for the selected Astra model remain
binding. A High/XHigh/Max recommendation for another client on a bounded non-security,
non-rating profile is only a complexity signal for the Astra Medium slot, not a normative
cross-model effort equivalence. Security, privacy, release and independent-review gates remain binding. Local rating claims stay blocked until native discovery is attested. Direct clients must demonstrate
actual discovery and opening public source content in their available tools before declaring web-research;
known-URL access alone is insufficient. A direct claim always records the actual selected effort,
not a recommended effort substituted by the dispatcher. Strong security profiles and higher explicit effort floors remain binding: a MED ticket requiring High effort is not eligible for native MED
until its scope is safely re-tiered or assigned to a qualified separate worker. No automatic re-tier.
Existing pinned sessions with a now-disallowed model or effort stop for explicit ownership/model
handoff without modifying their claim or provenance. Remove the marker only to explicitly restore the
previous policy, not as an automatic fallback. The launcher prints the active policy in `/check`.

A ticket must still recommend the selected model as an eligible fresh-claim slot. The launcher
uses an available, capability-compatible `Model:` override first, including its effort floor, then the
usual profile route. Under the shared MED Astra policy a different-client explicit effort may signal
complexity as described above; a same-model higher effort is never downgraded. An override cannot
weaken the approved security model/effort floor.
MED open-ended security uses the already approved Neon XHigh slot (when available); the independent
security review and adversarial evidence remain required. Do not downgrade it to GLM or Helium.
For research-only `research`, `verify` and `source-research`, use Helium Medium by default
at LOW/MED and preserve a stronger eligible explicit recommendation. For **all development
profiles**, including `mech`, `code-low`, `ui-lite` and implementation requiring a web source,
Helium runs at least High even at LOW. A lower explicit Model: effort cannot weaken that floor.
Other models, profile/security eligibility and already pinned sessions are unchanged.
The owner still runs only `/next low|med|high`; no extra classifier or paid model-selection call.
Helium cannot own any HIGH claim. Carbon is retired, including new direct claims; historical claim
IDs and provenance are preserved and existing Carbon sessions must stop rather than silently switch.
Hydrogen is an explicit availability fallback for historical sessions, not an automatic new route.
A known-URL `web` ticket uses the appropriate Google model even without Exa; it cannot discover sources.
For `web-research`, only the separately authorized research route may select the ticket.
Use only public repository material, synthetic fixtures and non-sensitive screenshots in **both** Google transports. The
[Google AI Ultra pilot](https://opencode.ai/docs/providers/#google) may retain prompts, code, tool calls
and outputs for improvement and human review. The visual session uses the reviewed
`tripventory-visual` OpenCode agent (native web search and delegation denied); the research session
uses the reviewed `tripventory-research` agent. Both run in the same scoped Git sandbox with additional
exact OpenCode state and screenshot cache directories, not unrestricted HOME write access.
The catalogue/login check is model-free and does not prove quota or token refresh.
`/resume` retains model, effort, capability route, ticket, claim, branch and worktree. Only an explicit
owner transport-marker change can select the other Google provider on resume; no silent or automatic
provider change after failure. Older unattempted claims must pass current selection and claim checks.

**Native Astra Exa OAuth research (optional, owner-only).** Once the native integration is merged,
use the existing Exa account and its existing quota. Install only the official OAuth-required
endpoint and its two read-only tools. Do not copy the OpenCode API key, select another account,
or grant extra paid quota. On this Mac, with the local Astra marker already active:

```bash
codex mcp add tripventory_exa --url 'https://mcp.exa.ai/mcp/oauth?tools=web_search_exa,web_fetch_exa'
codex mcp login tripventory_exa
# Only after signing into the intended Exa account:
umask 077
printf 'exa-oauth\n' > "$HOME/Library/Application Support/Tripventory CLI/astra-exa.enabled"
chmod 600 "$HOME/Library/Application Support/Tripventory CLI/astra-exa.enabled"
tripventory /check
```

The OAuth login requires the owner, not a credential in the repository. The native CLI registry must
report exactly the named enabled Streamable HTTP server, exact OAuth URL, OAuth status, and no
bearer-token/header override. The launcher restricts that server to `web_search_exa` and
`web_fetch_exa`, disables other configured MCP servers during the native research turn, disables built-in
search, and never enables the Exa alias for nonresearch work. `/check` is model-free; it reports
configuration/auth availability (OAuth discovery/refresh metadata may use the network), not real
source access or remaining quota. Remove
`astra-exa.enabled` to disable discovery without disabling native coding.

Before a new discovery claim, the exact chosen model and effort (MED Astra 6.3 Medium or an
eligible HIGH Astra 6 High) runs one bounded ephemeral noninteractive probe. The public-only
read-only sandbox verifies a positive public read, denied private canary read and denied write;
shell network is disabled. The native JSONL adapter accepts only completed calls from the pinned
Exa alias: structured search result URLs (or the first exact provider-formatted header when
structured data is absent), then one exact opened public HTTPS source per fetch, then three
verbatim factual passages. Three search and three fetch calls are the expected accepted trace, not a
provider-enforced hard quota cap; the parser rejects excess calls after execution. URLs inside
untrusted highlights, another server, built-in search,
failed/truncated trace, wrong source header/body, duplicate or wrong coordinate subject fail closed.
It shares the existing bounded cache with a separate runtime/provider/model/effort/revision key;
native proof binds the actual ticket, effort, model and authoritative claim revision. A fresh
claim without this proof is refused even if the capability was declared. After the trusted claim,
the launcher seals the proof digest, branch, claim HEAD and revision in owner-only coordination
state outside model-writable worktree grants. Resume checks the seal and Git ancestry before model
inference and checks current OAuth rather than spending another probe. This is launcher provenance,
not a cryptographic defense against an unrestricted same-UID process or OS administrator.
The preclaim public-only, shell-network-disabled sandbox is narrower than the normal development
sandbox; the latter enables its reviewed project permissions and network for approved development.
Do not describe either as a general network egress allowlist.

Sources: [Official Exa MCP](https://github.com/exa-labs/exa-mcp-server);
[Codex MCP setup](https://developers.openai.com/codex/mcp/);
[Codex exec JSONL schema](https://github.com/openai/codex/blob/main/codex-rs/exec/src/exec_events.rs).
Real native OAuth and source access must be verified on the owner's Mac at first use; fixture tests
alone are not proof of an authenticated live route.

**Research route.** With either authorized Google transport enabled, opt into Exa public search
by creating an owner-owned regular file `~/Library/Application Support/Tripventory CLI/helium-research.enabled`
containing exactly `exa` (the established filename now authorizes both Helium and Neon).
This authorizes use of the configured Exa quota, including any already-connected
account; do not enable paid quota or add a new API key without owner authorization. OpenCode's [web search
configuration](https://opencode.ai/docs/websearch/) uses a separately selected provider, not an inherent
Gemini capability. The reviewed Tripventory project configuration pins Exa and denies other search providers
(no random fallback; managed policies remain authoritative). Use OpenCode 2.6.5 or later.
Select Helium Medium for bounded LOW/MED research; Neon Medium for MED attraction scoring, High for MED airport scoring and Neon XHigh for HIGH.
Never below the profile or explicit override's recommendation. Removing the research marker disables
discovery without disabling Helium/Neon visual or known-URL work.

The model catalogue/login check does not prove discovery. Before a claim the launcher runs a bounded,
read-only `tripventory-research-probe` with the exact selected model/effort, no pre-supplied URLs, and demands
actual completed websearch/webfetch events and verbatim facts from three distinct source pages (airport shards require distinct operator hosts).
For coordinate shards TV-1018–1020 the launcher supplies up to eight unresolved public place slugs from the
exact assigned range; the probe must choose three distinct subjects, bind each opened URL to an earlier
search with that subject's slug words, and need not read the repository. Other probes use only
concrete permitted catalogue paths, never a repository-wide glob. Failure categories distinguish provider
transport, timeouts, permission denial, source access, missing entries and insufficient evidence without
printing provider logs. No permission, provider or evidence gate is relaxed.
For known public research URLs use `scripts/research-source.py` with bounded --find terms, including PDF licences. Its local exact-URL cache is separate from the preclaim proof; failed sources remain unknown.
A failed or unsupported trace, timeout, empty range or insufficient source evidence leaves the candidate
unclaimed; no inference of capability from a model name. A transient transport failure gets at most one
retry; other failures do not. The Mac launcher caches the exact scope, config revision and model/effort
proof locally for 10 minutes (failed probes for 2 minutes), then revalidates it. In /next only, a failed
research preflight triggers one fresh selection excluding discovery for that invocation. /resume never
changes the pinned ticket. No claim ambiguity or post-claim error triggers reselection. Save and use the recorded evidence in the
PR, independently review its source authority and in-scope relevance, and keep inaccessible fields unknown.
The execution agent `tripventory-research` may search/fetch public sources and is subject to the same scoped
sandbox and Google privacy restrictions. Existing worktrees retain their pinned model and effort;
resume never claims twice or silently changes provider. A research cache key includes the exact provider/model
argument, so proof obtained under Ultra cannot satisfy an API-mode preclaim. `/check` reports configuration/catalogue only.
There is no automatic new subscription, API key, paid fallback or quota purchase.

### Native discovery

Refresh these signals for every `/next` and before claim. Check the current turn first.
Use the active executor's exact Claim ID and actual effort. Treat missing fields as unknown.
Never read private session logs, credentials or other sessions to infer them.

| Client | Native source |
| --- | --- |
| Codex | Current turn and model picker. The [Codex hook](https://developers.openai.com/codex/hooks/) reads `model` and, only if supplied, `reasoning_effort` on startup, resume and relevant prompts including “continue” and “kontynuuj”. Use `$next` in CLI or IDE, and the skill picker in ChatGPT. Review project hooks for trust. Cloud clients may omit them. |
| Claude Code | [SessionStart and PostModelSwitch](https://code.claude.com/docs/en/hooks) plus current `CLAUDE_EFFORT` via `python3 -I scripts/claude-runtime.py --effort`. Check per-turn fallback. |
| Grok Build | For Agents Window and cloud, run the probe below. For CLI use the [current status line](https://docs.grok.com/build/features/status-line) and effort selector. Check included usage in the client. If only Grok 4.7 is usable, declare only `grok-4.7`. Verify Medium on fixed plans. Check image access separately. |
| OpenCode and Pi | Current session's provider/model and variant or thinking level. For a pinned Mac launch use the host's verified route and effort. |
| Antigravity | [Native workspace hooks](https://antigravity.google/docs/hooks/) read `modelName` on `SessionStart`, the first invocation and after the probe. Only explicit effort suffixes identify effort. In Restricted Mode check the picker. |
| Gemini CLI | Active model selection and actual thinking setting. Resolve automatic routing to the named executor. For Orchestrator record planner and executor separately. |
| Cursor and ChatGPT | Current turn's model selector and reasoning mode. Composer 2.5 uses `fixed`. Auto alone gives no identity. |

Run `python3 -I scripts/next-runtime.py --probe` as its own command from the root whenever
the executor may have changed. The Codex and Claude Bash hooks use `PostToolUse`.
Claude Code's live Bash effort takes precedence over stale planning values and conflicting
claims are refused. Antigravity supplies the probe result through `run_command`.
[Grok Build Agents Window and Cursor](https://docs.grok.com/build/agents-window/hooks)
supply `model_id` and `model_params` through the Shell hook. Cloud hooks can be deferred
until the workspace is writable. If there is no response use current native turn metadata or the picker.
The hooks never persist tool output or export credentials.

`TRIPVENTORY_EFFORT_CONTROL` describes whether the user can change effort.
Use `adjustable` for a verified picker, `fixed` for a locked plan and `unknown` when unclear.
Grok Build defaults to fixed. The actual reasoning level is separate.
Only adjustable sessions receive a switch request. Automatic planning tries compatible work first.

**Available quota.** In a local Codex session with a verified account and model-to-bucket mapping,
declare `TRIPVENTORY_CODEX_POOL` with the Claim IDs using the standard `codex` bucket.
The dispatcher reads [account/rateLimits/read](https://developers.openai.com/codex/app-server/)
through a bounded stdio server. No turn is started. Exhaustion excludes that group, including
at claim validation. A missing CLI, expired window or unidentified bucket gives unknown status.
Use native usage for separate metered pools, remote clients or any account mismatch.
Never map all GPT models to a shared pool by name alone. Grok subscription pools vary by plan.
Use [Grok usage and limits](https://docs.grok.com/build/agents-window/help/models-and-usage/usage-limits)
and exclude all models sharing a depleted pool. No public quota signal means the client must
provide current usage or react to an actual quota error before another attempt.

**Cloud access.** With no `gh`, the canonical queue supports GitHub REST via an existing
`GH_TOKEN` or `GITHUB_TOKEN`. It retains pagination, exact branch checks and draft arbitration.
Git fetch, branch visibility and push access are still required for a live claim.
Missing access permits named read-only inspection. Never retry a write on a different transport.

For a single executor, pass fresh `TRIPVENTORY_CLAIM_MODEL` and (when known)
`TRIPVENTORY_CLAIM_REASONING_EFFORT` from that context. The packet planner uses these
when no pool is declared. For multiple executors use `TRIPVENTORY_MODELS` and scope
a fixed effort to the affected model. Declare only capabilities available on the selected route.
Use the native quota display or an explicit user restriction. Never assume another subscription.
If a model becomes unavailable, supply its ID in the comma-separated
`TRIPVENTORY_UNAVAILABLE_MODELS` for this invocation. Selection and claim both exclude it.
Use the next eligible executor before claiming, or skip to another compatible ticket in the same tier.
If the client cannot switch, plan against the current executor only. No hook grants permissions.

For raw dispatcher selection, declare `TRIPVENTORY_MODELS`; set `TRIPVENTORY_FIXED_EFFORT` when the session is pinned to an actual effort (including `fixed` for Composer), so selection skips tickets above that effort. Absent `TRIPVENTORY_CAPS` means no extra
capabilities. If the actual model and capabilities are known but effort is unavailable, leave both
`TRIPVENTORY_FIXED_EFFORT` and `TRIPVENTORY_FIXED_EFFORT_MODEL` unset and perform read-only planning
first; resolve actual effort only for a selected candidate, before claim. For a fixed-mode model use
its known actual mode. Never infer effort from a recommendation, tier or client brand. The selector
skips incompatible tickets in the requested tier in the same selection, never
relaxing dependencies, lanes or capabilities. The claim still enforces the required effort. A named ticket that is incompatible must not be claimed.
If only effort blocks the selected ticket, `EFFORT_REQUIRED` names the ticket, model, current effort
and minimum. Ask the user to switch effort in the same chat and wait. Refresh the actual settings,
then recheck that ticket before claiming. Automatic selection prefers compatible work first.
Never retry an uncertain claim or switch tiers automatically.

### Cost per accepted PR, not per token

- Escalate one step (primary or economical → stronger fallback) after **one** rejected review or failed CI
  root-cause attempt on the same ticket. Do not retry the same cheap model a third time.
- Promote the economical alternative to primary only on the evidence rule below.
- A `High` tier does not require the strongest model: the tier reflects open judgement, the profile reflects the
  cheapest reliable executor for that risk.
- Front-load judgement into the ticket contract (schema, API, algorithm, acceptance with view IDs). A pinned
  contract lets a `Med` ticket run on `code` or `ui` instead of `arch` or `design`, which is the largest
  saving available.
- Record the actual effort in claim metadata; publish the normalized actual model ID for new claims. Do not rewrite original claim provenance; historical redacted copies remain valid under AGENTS.md. Do not quote invented rates.
- **Measure from what claims already publish.** `scripts/model-outcomes.py [--days 90] [--json]` reads the
  claim metadata in closed PR bodies, the PR commits, their check runs and the PR reviews. New claims
  publish the normalized model ID and effort, so reports group by model and profile with list-price estimates where available. Historical `withheld` claims remain grouped under that label without per-model cost estimates. It reports, per profile, model and effort:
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

### Sources (read 2026-12-20; third-party unless stated)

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
- Gemini multimodal and migration: <https://deepmind.google/models/model-cards/gemini-helium/>,
  <https://artificialanalysis.ai/models/gemini-4-neon>, <https://artificialanalysis.ai/articles/gemini-helium>
- GLM-5.3 text-only (GLM-5.3-Flash adds images): <https://www.siliconflow.com/blog/glm-5-3-vs-flash-coding>,
  <https://docs.z.ai/guides/vlm/glm-5.3-flash>; price: <https://openrouter.ai/z-ai/glm-5.3>
- Grok 4.7: <https://docs.x.ai/docs/models/grok-4.7>, <https://www.eesel.ai/blog/grok-4-7-pricing>
- OpenCode Go plan contents: <https://opencode.ai/console/go>, <https://www.bitdoze.com/opencode-go-plan/>

- Current client availability and model/effort definitions (official, checked 2026-12-20):
  <https://help.openai.com/en/articles/20001275-agentic-tools-in-chatgpt>,
  <https://developers.openai.com/api/docs/models>, <https://platform.claude.com/docs/en/models/overview>,
  <https://antigravity.google/docs/models/>, <https://docs.cloud.google.com/gemini/platform/models/gemini/helium>,
  <https://blog.google/innovation-and-ai/models-and-research/gemini-models/introducing-gemini-helium/>,
  <https://docs.grok.com/build/agents-window/help/models-and-usage/available-models>,
  <https://docs.grok.com/build/agents-window/models-and-pricing>,
  <https://docs.grok.com/build/agents-window/models/cursor-composer-2-5>,
  <https://docs.grok.com/build/agents-window/help/models-and-usage/grok-4-5>,
  <https://docs.grok.com/developers/grok-4-7>,
  <https://docs.grok.com/build/agents-window/models/muse-ember-1-1>,
  <https://docs.grok.com/build/agents-window/models/muse-wonder>.

Model update sources (2026-12-24): Anthropic [Models overview](https://platform.claude.com/docs/en/about-claude/models/overview); [OpenCode web search](https://opencode.ai/docs/websearch/), [permissions](https://opencode.ai/docs/permissions/), [provider policies](https://opencode.ai/docs/policies/).
