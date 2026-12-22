# Tripventory Connect: Distribution & Live Verification Checklist

> Not ready for distribution. Read-only DCR preview only; the production browser consent path and separately authenticated mutation approval are release blockers. Remote CIMD is disabled.

This checklist captures every external owner action required to publish Tripventory Connect across consumer AI ecosystems after deploying the backend.

## 0. First-party browser consent: implementation and release gate

This path is **not implemented**. Keep the Connect deployment flag off by default. The
existing enabled read-only DCR fixture is for controlled test clients, not evidence that
consumer browser consent works. Raw browser authorization GET/POST and authorization-code
exchange and client registration require an explicitly active, standalone `local` profile;
a mixed profile or default profile is insufficient. Outside that harness, discovery
advertises refresh/revocation but not creating new connections. Do not promise linking until the tests below pass.

- [ ] **Authorize entry and immutable request.** In `ConnectOAuthController` and
  `ConnectOAuthService`, validate the registered client and exact callback before redirecting
  anywhere. Validate response type, read-only scopes, resource audience and PKCE S256.
  Store the validated client ID, exact redirect, resource, ordered scope set, PKCE challenge,
  original state and expiry in a new Flyway migration and `JdbcConnectOAuthRepository`
  operation. Persist only the digest of a random short-lived request handle. Do not persist
  user-supplied return URLs, first-party access tokens or refresh tokens. On missing/invalid
  callback, show the error locally. Issue a no-store response and redirect only to the
  configured trusted first-party Web route with the opaque handle in the fragment.
- [ ] **First-party route and authentication.** Add a dedicated route to shared
  `domain/AppRoute.kt` and its URL codec, with a Web-hosted consent surface in
  `AppRouteHost.kt`. Use the existing Web `GoogleAuthProvider` /
  `WasmCookieAuthSessionClient` and `/api/v1/auth/sessions/google` or `/refresh`
  for normal sign-in/session recovery. Preserve the handle across sign-in, not in history,
  analytics, logs or persistent browser storage. Use the existing authenticated
  `TravelDataApi` transport for JSON claim and decision calls (handle in body).
  Require a valid `FirstPartySessionAuthenticationToken`; the
  `AuthenticatedSessionPrincipal` already contains both user ID and session ID.
  Do not accept refresh cookies directly as consent authentication, broaden cookie scope,
  or send any session credential in a URL.
- [ ] **Claim, review and decide.** In a first-party controller under
  `/api/v1/connect/consent`, atomically bind the unexpired request on first authenticated
  claim to both that principal's user and session; same-session refresh can reread it, but a
  different account/session cannot claim or consume it. Show the server-owned client name
  and exact read permissions with explicit Approve and Deny controls. No approval on load
  or sign-in. In one DB transaction, revalidate the registered callback, consume the request
  exactly once for that same principal before issuing a code with existing
  `ConnectOAuthService` helpers, and never issue a code for denial. Reject expired handles
  and stale clients, and clean up expired records. Remove or close the legacy raw-form
  authorization decision path for browser operation; it must not bypass the consent record.
- [ ] **Safe return.** Return only the server-constructed registered callback URL for the
  explicit decision. Preserve original state and issuer; use the PKCE-bound code on approval
  and the standard access-denied outcome on denial. The first-party Web page performs
  top-level navigation, never forwards its bearer header, and drops the handle from browser
  history. Expired and invalid requests show a first-party recovery view without offering
  arbitrary navigation.
- [ ] **Production-profile proof without live providers.** Add HTTP integration using the
  production `SecurityConfiguration`, real PostGIS and real
  `FirstPartySessionAuthenticationFilter`, with a deterministic Google credential verifier
  fixture, not the permissive local user resolver. Verify disabled routes, anonymous and
  Connect bearer rejection, exact-callback validation, claim after normal sign-in, no code
  prior to click, successful/denied returns, wrong account/session and expiry, one decision
  under concurrent requests, and exchange with the bound client/redirect/PKCE. Add actual
  phone and wide browser evidence against the first-party Web/API origins, including
  sign-in recovery and denial; check the response/URL never carries a session credential.
- [ ] **Separate scope.** Even after the browser read-only flow passes, keep MCP writes
  unadvertised and uncallable. Write approval needs a separately authenticated first-party
  action bound to the exact operation, payload, account and connection, plus its own tests.
  Real provider account linking and directory submission are later acceptance gates.

## 1. Infrastructure & Environment Variables
- [ ] Provision public HTTPS domain for `TRIPVENTORY_CONNECT_ISSUER_URL` (e.g. `https://api.tripventory.app`).
- [ ] Set `TRIPVENTORY_CONNECT_RESOURCE_URL=https://api.tripventory.app/mcp`.
- [ ] Set `TRIPVENTORY_CONNECT_WEB_BASE_URL=https://tripventory.app`.
- [ ] Keep `TRIPVENTORY_CONNECT_ALLOW_LOOPBACK=false` in production.
- [ ] Verify discovery endpoints respond `200 OK` over HTTPS:
  - `/.well-known/oauth-protected-resource`
  - `/.well-known/oauth-authorization-server`
- [ ] Verify unauthenticated `POST /mcp` returns `401 Unauthorized` with `WWW-Authenticate: Bearer resource_metadata="https://api.tripventory.app/.well-known/oauth-protected-resource"`.

## 2. OpenAI ChatGPT (Plugins / Apps Directory)
- **Private / Custom test:** ChatGPT → Settings → Connectors / Plugins → Add custom MCP server → `https://api.tripventory.app/mcp`.
- **OAuth settings:** Confirm RFC 9207 `iss` is returned on redirects so ChatGPT uses the stable callback `https://chatgpt.com/connector_platform_oauth_redirect` and CIMD (`https://chatgpt.com/oauth/client.json`).
- **Public submission:**
  - [ ] Package plugin ZIP for OpenAI Plugin Portal referencing `https://api.tripventory.app/mcp`.
  - [ ] Declare `get_profile` (`_meta["openai/profile"]: true`) and interactive MCP Apps UI resources (`ui://tripventory/*`).
  - [ ] Attach privacy policy URL, support contact, and reviewed screenshots.
  - [ ] Complete OpenAI review & verify live OAuth linking from a real ChatGPT account.

## 3. Anthropic Claude (Connectors Directory)
- **Private / Custom test:** Claude → Plugins / Connectors → Add custom connector → `https://api.tripventory.app/mcp` (keep Automatic registration / DCR enabled).
- **Public submission (`claude.ai/directory`):**
  - [ ] Verify all tool annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`) match actual side effects.
  - [ ] Verify interactive MCP Apps views render cleanly in sandboxed iframes on Claude web, desktop, and mobile.
  - [ ] Submit connector listing with privacy policy and test credentials/demo instructions.

## 4. Google Gemini (Consumer Custom Connected Apps, CLI & Enterprise)
- **Verified consumer constraints (Dec 2026):** 18+, US region, personal Google Account (not Workspace/school), Gemini Apps Activity ON.
- **Consumer custom app setup:** On `gemini.google.com`, go to **Settings → Personal Intelligence → Connected Apps → Custom apps → Add a custom app**, enter `https://api.tripventory.app/mcp`, click **Next**, and approve OAuth scopes. (Once linked on web, syncs to Gemini mobile.)
- **Gemini CLI / Enterprise:** Add `https://api.tripventory.app/mcp` as a remote HTTP MCP server with OAuth (supports Workspace accounts globally; Gemini Enterprise also renders MCP Apps).
- **Public catalog:**
  - [ ] Monitor/apply to the Google Connected Apps Platform when open to general third-party vendors.

## 5. Live End-to-End Verification Scenarios
Once live accounts are connected, execute:
1. "Which countries have I not visited yet?"
2. "Recommend five spectacular destinations I can visit over a long weekend."
3. "Find unvisited places with a Tripventory experience score above 9."
4. "Analyze my Boeing 747 flight history."
5. "Which aviation achievements am I closest to completing?"
6. "Import flights from this booking confirmation" (confirm preview → duplicate skip → commit).
7. "Compare my travel statistics from the last three years."
8. "Create an Instagram-ready annual Travel Wrapped summary from my real data."
