# Tripventory Connect: Distribution & Live Verification Checklist

> Not ready for distribution. Read-only DCR preview only; the production browser consent path and separately authenticated mutation approval are release blockers. Remote CIMD is disabled.

This checklist captures every external owner action required to publish Tripventory Connect across consumer AI ecosystems after deploying the backend.

## 1. Infrastructure & Environment Variables
- [ ] Provision public HTTPS domain for `TRIPVENTORY_CONNECT_ISSUER_URL` (e.g. `https://api.tripventory.app`).
- [ ] Set `TRIPVENTORY_CONNECT_RESOURCE_URL=https://api.tripventory.app/mcp`.
- [ ] Set `TRIPVENTORY_CONNECT_WEB_BASE_URL=https://tripventory.app`.
- [ ] Keep `TRIPVENTORY_CONNECT_ALLOW_LOOPBACK=false` in production.
- [ ] Verify discovery endpoints respond `200 OK` over HTTPS:
  - `/.well-known/oauth-protected-resource`
  - `/.well-known/oauth-authorization-server`
  - `/.well-known/openid-configuration`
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
