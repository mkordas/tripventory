# Tripventory Connect: Distribution & Live Verification Checklist

> Pending live verification. Production linking defaults to off. Do not enable the local profile on a deployment.

## 0. ChatGPT consent and visit review

- [ ] Apply V1200_1274 and deploy the Web shell and API together. Verify the Web session uses the correct API origin, Google client and HTTPS cookie settings. Disable framing of the Web shell and redact request headers, OAuth codes and bodies in logs.
- [ ] Configure TRIPVENTORY_CONNECT_ENABLED=true, TRIPVENTORY_CONNECT_DCR_ENABLED=true and TRIPVENTORY_CONNECT_CHATGPT_REDIRECT_URI with the exact callback shown by ChatGPT. For RFC 9207 this is normally https://chatgpt.com/connector_platform_oauth_redirect. An empty callback disables browser linking. Do not enable remote CIMD.
- [ ] Request discovery:read travel:read for planning. Add visits:request explicitly for visit proposals. No grant permits direct MCP writes. Verify claim, deny, state and issuer return, PKCE exchange, replay, expiry, account isolation, revocation and deletion with a disposable account.
- [ ] Validate ChatGPT search_places using a linked city and attraction. Check missing permissions, both filters, pagination and missing city links. A missing result conveys no visit status.
- [ ] Ask for a visit, follow the returned /#connect= link in the signed-in Web app and verify place, date and account. Approval writes once, denial writes nothing. Re-query history. A proposal expires after ten minutes. Unused rows are purged during subsequent request creation.
- [ ] Verify desktop and phone sign-in, explicit approval, denial and cancellation. Check that logs, browser storage and history contain no session or consent secrets. Publish only after live verification. Roll back by disabling Connect.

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
