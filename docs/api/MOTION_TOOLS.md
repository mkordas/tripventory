# Motion authoring MCP v1

The owner desktop integration is **off by default**. TV-523 supplies the resource server and an in-process consent handoff for a trusted connector. It does not configure ChatGPT, issue public OAuth credentials, or change Tripventory Connect. TV-530 covers the wider creation workflow. TV-548 requires a positive security audit, actual compatible client, verified identity and consent, revocation exercise and owner configuration before activation ([OD-21 and OD-48](../architecture/OWNER_DECISIONS.md)). The [portable authoring pack](motion/authoring.md) and file/paste path have no MCP dependency.

## Authorization boundary

- The isolated Spring chain exists only with `tripventory.motion.mcp.enabled=true`, an exact `client-id` and an HTTPS `resource` ending in `/api/v1/motion/mcp` under that prefix. No default issuer, owner or client is trusted. The TV-520 product-owner allowlist applies at delegation, ticket issuance, admission and service dispatch.
- The trusted bridge must authenticate the client, resolve the owner from a verified server session, obtain explicit consent for that resource and the selected operations, and hold the returned `MotionToolDelegations.Grant` privately. Pass only those verified values to `delegate`. Never derive any of them from tool arguments, forwarded headers or MCP client metadata. There is no HTTP grant or ticket minting method.
- Consent lasts at most 15 minutes. For each POST the bridge calls `grant.issue(body)` on the exact UTF-8 request and sets the opaque ticket only in the Authorization Bearer header. Keep it out of prompts, URLs, telemetry, logs and tool results. The server stores hashes of ticket and body, up to 128 outstanding tickets, each valid for less than 60 seconds. First redemption consumes it even on body mismatch. Use a fresh ticket on retry.
- On disconnect, logout, consent withdrawal or loss of the authenticated session the bridge must call `grant.revoke()` immediately. Revocation invalidates unredeemed tickets and blocks further issuance. Consent is rechecked after reading the body. Already admitted operations can finish. Grants, tickets and TV-520 drafts are process-local. Restart invalidates them. A distributed deployment would need shared atomic admission and revocation before activation.
- This is a bridge contract for a server client. Direct use of a reusable ChatGPT, Google, Connect or Tripventory session credential is unsupported. Real provider compatibility, bridge lifecycle and deployment controls including HTTPS termination, host validation, request limits and credential redaction remain TV-548 gates.

## Wire contract

Send one JSON-RPC 2.0 object per HTTPS POST to `/api/v1/motion/mcp`. Use `application/json` with UTF-8, at most 2 MiB. No batches, query, cookie, browser origin, session ID, streaming, or content encoding. The server rejects ambiguous credentials and unsupported versions. Responses are non-cacheable. Transport failures have empty bodies. A missing, spent, expired or invalid ticket yields HTTP 401.

Initialize with `protocolVersion` set to `2025-11-25`, `clientInfo` and `capabilities` objects. Send `MCP-Protocol-Version: 2025-11-25` thereafter, including on `notifications/initialized` (HTTP 202). The stateless server supports `ping`, `tools/list` and `tools/call`. Request IDs are signed 64-bit integers or 1–64 ASCII letters, digits, dots, underscores or hyphens. Pass a tool `name` and an explicit `arguments` object. No other fields are accepted. Each tool name is a separate opt-in scope. Listing and capability discovery respect the grant.

| Tool | Required arguments | Outcome |
| --- | --- | --- |
| `CAPABILITIES` | Empty object | Current v2 schema, catalogue of components, version, limits and allowed operations |
| `QUERY_FACTS` | `subjects`, `locale` | Public TV-516 snapshot, hash, inert attributions and exclusions |
| `VALIDATE_DRAFT` | `scriptJson`, `factSubjects`, `locale` | Validity, hash if valid, error codes, snapshot hash and static Doctor status |
| `CREATE_DRAFT` | `scriptJson`, `factSubjects`, `topicRef`, `idempotencyKey` | Unapproved revision 1, draft ID and hash. Reuse the key for identical retries |
| `REVISE_DRAFT` | `draftId`, `expectedRevision`, `expectedScriptHash`, `scriptJson`, `factSubjects` | Next unapproved revision through TV-520's typed ReplaceScript operation. Stale revision or hash fails |
| `GET_STATUS` | `draftId` | Current owner's draft status without script contents |

Subject arrays contain up to 25 distinct public IDs. Use an empty factSubjects array for a script without facts. Nonempty factSubjects also require QUERY_FACTS. Supply the entire editorial v2 document as a string up to 256 KiB. No instructions, arbitrary URL fetching, code execution, private history, claim approval, autonomous rendering or publication are supported. Device preview, approval and export remain separate actions.

Tool results include structuredContent and equivalent JSON text. A domain denial sets isError and returns only a stable code. Invalid arguments and missing scopes return JSON-RPC errors −32602 and −32003 respectively. Validation can return valid=false without a tool error. Never treat static diagnostics as approval.
