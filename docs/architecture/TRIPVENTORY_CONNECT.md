# Tripventory Connect: External AI Ecosystem Integration (ADR & Architecture)

> **Implementation status: internal read-only preview, disabled by default.** Tables describing full provider support and write flows below are design targets, not shipped behavior. Remote CIMD and all mutations are disabled. The enabled preview accepts registered DCR clients and read-only scopes only.
>
> Before production rollout: add an authenticated first-party consent screen with an expiring one-time authorization request bound to the exact client, redirect, scope, user and PKCE challenge; test real browser sign-in, approval and denial under production security. Before enabling writes, add a separate first-party recorded approval (bound to user, connection, operation and payload) and test approval, rejection, cross-connection isolation and replay. Preview tokens are not approval. Before enabling remote CIMD, use connection-bound address validation and cap the response stream before buffering; advertise only implemented client authentication methods.


**Status:** Implemented (PR branch `feat/tripventory-connect`)
**Date:** 2026-12-22
**Scope:** Provider-neutral remote MCP server, OAuth 2.1 Authorization Server & Resource Server, MCP Apps interactive UI, safe write confirmations, and Settings management UI across OpenAI ChatGPT, Anthropic Claude, and Google Gemini.

---

## 1. Architecture Decision Record (ADR)

### Context
Users increasingly interact with personal data through external consumer AI assistants (ChatGPT, Claude, Gemini). Tripventory already holds authoritative personal travel history, flights, airports, curated experience scores, achievements, collections, trips, and Travel Wrapped summaries in a Kotlin/Spring Boot modular monolith backed by PostgreSQL/PostGIS.

### Decision
Implement **Tripventory Connect** as a single, provider-neutral **remote Model Context Protocol (MCP)** integration layer embedded inside the existing Tripventory backend modular monolith — no extra microservice, no duplicate business logic, and no mandatory internal LLM gateway.

```
External AI assistants (ChatGPT, Claude, Gemini, future MCP clients)
        │  HTTPS + Bearer tvc_at_* (OAuth 2.1 + PKCE S256 + RFC 8707)
        ▼
Provider-neutral adapters (RFC 9728, RFC 8414, RFC 9207, CIMD/DCR, MCP Apps UI)
        │
        ▼
Remote MCP Server (POST /mcp, Streamable HTTP, protocol 2025-11-25)
        │  Scope checks · Argument validation · Audit log · Micrometer metrics
        ▼
Authorization & Confirmation Layer (ConnectOAuthService, ConnectConfirmationService)
        │
        ▼
Existing Tripventory Domain Services (single source of truth)
```

### Key Choices & Rationale
- **In-process modular monolith (`io.tripventory.connect`):** Zero extra deployment hops, reuses transactional boundaries (`UserTimelineLock`), Flyway migrations, PostGIS, Micrometer, and `PiiRedactor`.
- **Streamable HTTP transport (`POST /mcp`):** Current MCP standard (`2025-11-25`), stateless and horizontally scalable. `GET /mcp` returns `405 Method Not Allowed` for stateless operation; `DELETE /mcp` returns `204 No Content`.
- **Zero-LLM-cost deterministic execution:** External AI assistants invoke deterministic Tripventory services directly; Tripventory does not pay for an extra LLM hop per tool call.
- **Open MCP Apps standard (`io.modelcontextprotocol/ui`):** Single self-contained dark-themed HTML views (`ui://tripventory/*`, MIME `text/html;profile=mcp-app`) work across both ChatGPT and Claude (plus Gemini Enterprise), with plain-text + `structuredContent` fallback for non-UI clients.
- **Strict Kotlin-only compliance:** Product code is pure Kotlin; MCP Apps views are self-contained vanilla HTML/CSS/JS bundles in `backend/src/main/resources/connect/ui/` (< 512 KB each).

### Alternatives Rejected
- **Separate Node/TypeScript MCP gateway:** Violates repository Kotlin-only policy (`verifyKotlinOnly`) and duplicates auth/domain contracts.
- **Exposing raw REST endpoints as OpenAPI actions:** Creates tool explosion, loses progressive discovery, and lacks MCP Apps UI, resources, prompts, and standardized OAuth metadata discovery.
- **Accepting third-party or first-party app tokens (`tvs_at_*`) on `/mcp` or vice versa:** Violates audience binding and enables token passthrough / confused-deputy attacks.

---

## 2. Verified 2026 Provider Capability Matrix

Capabilities below were verified against official provider documentation as of December 2026. Consumer integrations are strictly distinguished from Enterprise, CLI, and Developer API offerings.

| Capability | OpenAI ChatGPT (Plugins / Apps) | Anthropic Claude (Connectors) | Google Gemini (Consumer Apps) | Google Gemini (Enterprise / CLI / API) |
|---|---|---|---|---|
| **Consumer integration path** | Plugins / custom MCP server in ChatGPT (web, desktop, mobile) | Custom Connectors & Directory (`claude.ai/directory`) on web, desktop, mobile, Cowork | Custom Connected Apps via `Settings → Personal Intelligence → Connected Apps → Custom apps` (web setup, syncs to mobile) | Enterprise: Custom MCP data store; CLI: remote HTTP MCP; API: function calling (NOT consumer app) |
| **MCP transport** | Remote Streamable HTTP (`/mcp`) | Remote Streamable HTTP (`/mcp`) | Remote Streamable HTTP (`/mcp`) | Enterprise/CLI: Streamable HTTP; API: developer-managed |
| **OAuth 2.1 + PKCE S256** | Required for user data; RFC 9728 + RFC 8414 + RFC 8707 `resource` | Required for user data; RFC 9728 + RFC 8414 | Supported (OAuth 2.1 + DCR or manual Client ID/secret) | Supported in Enterprise & CLI; API uses developer auth |
| **Client registration** | **CIMD** (preferred) & **DCR** (RFC 7591); optional `private_key_jwt` & mTLS | **DCR** (RFC 7591) & **CIMD** | **DCR** (automatic) or manual Client ID/secret | Enterprise/CLI: OAuth client config |
| **RFC 9207 `iss` parameter** | Required for stable redirect (`https://chatgpt.com/connector_platform_oauth_redirect`) | Recommended / supported | Recommended / supported | Standard OAuth 2.1 |
| **Multi-account profile tool** | Supported via `_meta["openai/profile"]: true` + `outputSchema` | Standard tool discovery | Standard tool discovery | N/A |
| **Interactive UI** | **MCP Apps** (`ui://`, `text/html;profile=mcp-app`, JSON-RPC over `postMessage`) + `window.openai` alias | **MCP Apps** (`ui://`, `text/html;profile=mcp-app`) across Free/Pro/Max/Ultra/Team/Enterprise | Text & structured tool results (consumer UI rendering not guaranteed) | **Gemini Enterprise** supports MCP Apps; CLI is text-only |
| **Read / Write safety** | Tool `annotations` (`readOnlyHint`, `destructiveHint`, `idempotentHint`) + server confirmation tokens | Per-tool Always Allow / Auto mode / approval prompts + server confirmation tokens | Starts new tools on **Always ask**; manual confirmation for writes | Enterprise admin governance + server confirmation tokens |
| **Eligibility / limitations** | Paid/eligible workspaces & consumer plans; ZIP review for public listing | Free, Pro, Max, Ultra, Team, Enterprise | **Verified consumer limit:** 18+, **US only**, **personal Google Account** (no Workspace/school), **Apps Activity ON** | Enterprise requires GCP project; CLI works with Workspace accounts |
| **Public distribution** | OpenAI Plugin Portal ZIP submission & review | Anthropic Connectors Directory (`claude.ai/directory`) submission | Google Connected Apps Platform (early/partner path) | Cloud Marketplace / partner plugins (Enterprise) |
| **Tripventory status** | `AVAILABLE` | `AVAILABLE` | `REGIONAL_LIMITED` (custom app URL; US/18+/personal) | Supported via standard `/mcp` endpoint |

---

## 3. Authentication, Authorization & Security Threat Model

### OAuth 2.1 Implementation
- **Discovery endpoints:**
  - `GET /.well-known/oauth-protected-resource` (and `/.well-known/oauth-protected-resource/mcp`) — RFC 9728.
  - `GET /.well-known/oauth-authorization-server` — RFC 8414.
  - `GET /.well-known/openid-configuration` — OIDC Discovery (for Workspace domain verification & `userinfo`).
- **Token format & storage:**
  - Opaque prefixed tokens: `tvc_at_` (access, 15m TTL), `tvc_rt_` (refresh, 30d TTL, rotated on use), `tvc_code_` (auth code, 5m TTL, single-use), `tvc_cfm_` (mutation confirmation, 10m TTL, single-use).
  - Only **SHA-256 hashes** are persisted in PostgreSQL.
  - All tokens/codes are redacted in logs by `PiiRedactor`.
- **Scopes (least-privilege defaults):**
  - `profile:read` — Opaque stable profile identifier and display name.
  - `travel:read` — Visited/unvisited countries, timeline, statistics, achievements, collections, Travel Wrapped.
  - `flights:read` — Flight history, upcoming flights, aviation statistics.
  - `discovery:read` — Public/curated destination search, experience scores, airport intelligence, recommendations.
  - `trips:read` — Existing planned trips and itineraries.
  - `trips:write` — Create/update planned trip drafts, add planned visits (confirmation required for visits).
  - `flights:write` — Preview and confirm flight imports (explicit confirmation token required).
  - `openid`, `email` — Optional identity claims for enterprise domain checks.

### Threat Mitigations
| Threat | Mitigation |
|---|---|
| **Token passthrough / confused deputy** | `ConnectBearerAuthenticationFilter` accepts `tvc_at_*` **only** on `/mcp` and `/oauth2/userinfo`; `/api/v1/**` rejects `tvc_at_*` with `401`. Strict RFC 8707 `resource` / `aud` verification. |
| **Authorization server mix-up** | RFC 9207 `iss` parameter included on every authorization redirect (success and error); `authorization_response_iss_parameter_supported: true`. |
| **Refresh token theft / replay** | Single-use refresh token rotation within a `token_family`. Replaying a rotated refresh token immediately revokes the entire token family. |
| **SSRF via CIMD client metadata URLs** | Remote metadata is disabled pending safe egress and a byte-capped response stream. |
| **Open redirect / scheme injection via DCR** | HTTPS redirect URIs required (loopback `http://localhost` / `http://127.0.0.1` permitted only when explicitly allowed in non-prod). `javascript:` and `data:` URIs rejected. |
| **Cross-tenant data access** | Every repository query and domain service call scopes strictly to the authenticated `userId` resolved from the verified `tvc_at_*` token — never from tool arguments. |
| **Prompt injection / coerced mutations** | Destructive/sensitive writes require a server-issued, short-lived, user-bound, payload-SHA256-bound `confirmationToken` (`tvc_cfm_*`). A model-supplied `approved: true` is never accepted. All string arguments are bounded in length. |
| **Duplicate records on retry** | Writes accept `idempotencyKey` persisted in `connect_idempotency_key`; duplicate flight/visit detection reuses existing domain checks. |
| **Brute force / abuse** | `AbuseLimitFilter` rate-limits `/oauth2/register`, `/oauth2/token`, and `/mcp` via the durable PostgreSQL-backed `IpRateLimiter` (`JdbcIpRateLimiter`). |
| **Privacy & GDPR erasure** | All `connect_*` user tables carry `ON DELETE CASCADE` to `app_user(id)`. Disconnecting revokes all tokens immediately. `connect_audit_log` stores metadata only (event type, tool name, outcome, correlation ID) — never raw prompts or PII payloads. |

---

## 4. Canonical MCP Surface

### Tools (18 tools)
| Tool | Scope | Mode | UI View | Domain Service Reuse |
|---|---|---|---|---|
| `get_profile` | `profile:read` | Read | — | `UserProfileService` (`_meta["openai/profile"]: true`) |
| `get_travel_overview` | `travel:read` | Read | `travel-overview` | `DashboardSummaryService`, `OverviewStatsService`, `RarestFindsService` |
| `list_countries` | `travel:read` | Read | `travel-overview` | `CountryCatalogService`, `CountryReasonsService` |
| `search_travel_history` | `travel:read` | Read | — | `LogbookService`, `VisitEpisodeService` |
| `get_achievements_and_collections` | `travel:read` | Read | `achievements-wrapped` | `AchievementService`, `CollectionService`, `AlmostCompleteReader` |
| `get_travel_wrapped` | `travel:read` | Read | `achievements-wrapped` | `MotionExportFactsService`, `OverviewStatsService` |
| `search_flights` | `flights:read` | Read | `flight-log` | `FlightHistoryService`, `FlightTimelineService` |
| `get_aviation_statistics` | `flights:read` | Read | `flight-log` | `FlightStatisticsService`, `FlightFirstTimeService`, `LostToTimeService` |
| `get_airport_profile` | `discovery:read` | Read | — | `AirportSnapshotService`, `AirportKnowledgeService`, `AirportIntelligenceService` |
| `search_places` | `discovery:read` | Read | `recommendations` | `JdbcPlaceSearchRepository`, `ExploreService`, `SightCatalogService` |
| `get_place_details` | `discovery:read` | Read | — | `PlaceSnapshotService`, `ExperienceGuideService` |
| `get_visit_recommendations` | `discovery:read` | Read | `recommendations` | `ExploreService`, `ExperienceGuideService`, `AlmostCompleteReader` |
| `list_trips` | `trips:read` | Read | — | `RoadTripService`, `FlightHistoryService` (`PLANNED`) |
| `create_trip_draft` | `trips:write` | Write (PLANNED only) | — | `RoadTripService` |
| `update_trip` | `trips:write` | Write | — | `RoadTripService` |
| `preview_flight_import` | `flights:write` | Preview | `import-preview` | `TravelTextParsingService`, `FlightHistoryService` |
| `confirm_flight_import` | `flights:write` | Confirm (token) | — | `ManualFlightService` |
| `record_place_visit` | `trips:write` | Preview/Confirm | — | `VisitEpisodeService` |

### Resources
- `tripventory://profile/summary` — JSON summary of travel footprint and counts.
- `tripventory://countries/coverage` — JSON country coverage by status and continent.
- `ui://tripventory/travel-overview` — MCP Apps HTML view (`text/html;profile=mcp-app`).
- `ui://tripventory/flight-log` — MCP Apps HTML view (`text/html;profile=mcp-app`).
- `ui://tripventory/recommendations` — MCP Apps HTML view (`text/html;profile=mcp-app`).
- `ui://tripventory/import-preview` — MCP Apps HTML view (`text/html;profile=mcp-app`).
- `ui://tripventory/achievements-wrapped` — MCP Apps HTML view (`text/html;profile=mcp-app`).

### Prompts
- `weekend_getaway_planner`
- `aviation_aircraft_analysis`
- `annual_travel_wrapped`
- `achievement_completion_hunter`
- `booking_confirmation_import`

---

## 5. Deployment Configuration

Configure via environment variables (defaults in `backend/src/main/resources/application.yml`):

```yaml
tripventory:
  connect:
    issuer-url: ${TRIPVENTORY_CONNECT_ISSUER_URL:https://api.tripventory.app}
    resource-url: ${TRIPVENTORY_CONNECT_RESOURCE_URL:https://api.tripventory.app/mcp}
    web-base-url: ${TRIPVENTORY_CONNECT_WEB_BASE_URL:https://tripventory.app}
    access-token-ttl: 15m
    refresh-token-ttl: 30d
    confirmation-ttl: 10m
    auth-code-ttl: 5m
    dcr-enabled: true
    allow-loopback-redirects: false
```

## 6. Remaining External Owner Actions for Public Distribution

See `docs/ops/connect/DISTRIBUTION_CHECKLIST.md` for step-by-step instructions. Summary:
1. **Production domain & TLS:** Provision `TRIPVENTORY_CONNECT_ISSUER_URL` and `TRIPVENTORY_CONNECT_RESOURCE_URL` with valid public HTTPS TLS.
2. **OpenAI ChatGPT Plugin Portal:** Package and submit the plugin ZIP referencing `https://api.tripventory.app/mcp`, OAuth endpoints, and screenshots.
3. **Anthropic Connectors Directory:** Submit the verified MCP endpoint and privacy policy to `claude.ai/directory`.
4. **Google Connected Apps Platform:** Register for the public Gemini Connected Apps catalog when open to general third-party developers; in the meantime US/18+/personal Gemini users can add the MCP URL directly via Custom apps.
5. **Live account verification:** Test interactive OAuth linking against live ChatGPT, Claude, and Gemini consumer accounts (requires owner credentials).
