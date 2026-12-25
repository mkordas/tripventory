# Abuse limits (TV-1006)

Tripventory enforces durable AI parse quotas and durable, bounded per-IP token buckets in PostgreSQL so limits survive restarts and share state across multiple backend replicas. Over-limit responses return HTTP `429 Too Many Requests` with a single `Retry-After` header (whole seconds) and `Cache-Control: no-store`. Problem responses follow the shared envelope (`code`, localized `detail`, optional `reason`, `requestId`).

## AI travel-text parsing

- **Per user:** `tripventory.abuse-limits.ai-parse.per-user-daily` (default `100`) successful `POST /api/v1/proposals/travel-text` calls per UTC calendar day, stored in `ai_parse_user_daily` (`V1006__ai_parse_quota.sql`).
- **Global:** `tripventory.abuse-limits.ai-parse.global-daily` (default `10000`; `0` disables the cap) across all users in `ai_parse_global_daily`. When exhausted, parsing is unavailable until the next UTC day: `GET /api/v1/proposals/travel-text/status` reports `available: false`, and parse attempts return `503` with `code: ai_parse_global_limit`.
- Per-user exhaustion returns `429` / `too_many_requests` with `Retry-After` until the next UTC midnight.

Environment overrides: `TRIPVENTORY_AI_PARSE_USER_DAILY`, `TRIPVENTORY_AI_PARSE_GLOBAL_DAILY`.

## Travel Story audio & reconstruction quotas (TV-1187)

Chunked long voice recordings consume dedicated **audio-minute** quotas, never the AI parse quota per internal chunk. One logical story reconstruction consumes one story-parse call when explicitly requested by the user.

- **Audio seconds per user per UTC day:** `tripventory.abuse-limits.story-audio.per-user-daily-seconds` (default `3600`, i.e., 60 min/day), stored in `story_audio_quota_user_daily`.
- **Audio seconds global per UTC day:** `tripventory.abuse-limits.story-audio.global-daily-seconds` (default `360000`, `0` disables the cap), stored in `story_audio_quota_global_daily`.
- When either limit is reached, uploading a chunk returns `429` (user) or `503` (global) with `Retry-After` and preserves the existing draft and transcript without losing any previously transcribed audio.
- Environment overrides: `TRIPVENTORY_STORY_AUDIO_USER_DAILY_SECONDS`, `TRIPVENTORY_STORY_AUDIO_GLOBAL_DAILY_SECONDS`.

## Durable per-IP token buckets

All per-IP rate limits share state in PostgreSQL table `abuse_rate_limit_bucket` (`V1006_1__durable_ip_rate_limits.sql`) using PostgreSQL's `clock_timestamp()`, exact integer token-millisecond accounting, and atomic updates so concurrent bursts across replicas cannot exceed configured capacities.

### Storage bounds and privacy boundaries

- **No raw IP persistence or logging:** Raw client IP addresses, `X-Forwarded-For` values, share tokens, request paths with tokens, request bodies, `hash-key` secrets, and derived bucket digests are never logged and raw IPs are never stored.
- **Scope-isolated cryptographic digests:** Client addresses are canonicalized (RFC 5952 IPv6, IPv4-mapped IPv6 collapsed to IPv4, optional brackets/ports/zone IDs stripped) and hashed per scope (`auth_sessions`, `public_snapshots`, `connect_endpoints`) so database records cannot be correlated across endpoints. Configure a randomly generated, deployment-managed key of at least 32 bytes using `tripventory.abuse-limits.hash-key` (`TRIPVENTORY_ABUSE_LIMIT_HASH_KEY`) on all replicas before public use. HMAC-SHA256 protects the digests against offline address enumeration if database storage is exposed but the secret remains separate. Without that key, the limiter logs a configuration warning and uses one conservative shared bucket per scope; the persisted key contains no address-derived data. No per-IP unkeyed hash is persisted. Keep the key stable across restarts and replicas; coordinate any rotation after the previous buckets expire so a mixed-key rollout cannot multiply the burst allowance.
- **Automatic short retention:** Each bucket row sets `expires_at` to the instant its tokens refill back to full capacity (typically seconds to a few minutes). A scheduled lock-free retention sweep (`JdbcIpRateLimiter.purgeExpiredBuckets`) deletes expired rows every minute eligible for deletion when refilled; the periodic bounded sweep can delay physical deletion, especially during downtime or a backlog.
- **Bounded cardinality:** Each scope tracks at most `tripventory.abuse-limits.max-buckets-per-scope` (default `10000`, env `TRIPVENTORY_ABUSE_LIMIT_MAX_BUCKETS_PER_SCOPE`) active per-IP rows. If high-cardinality IP churn saturates active slots, unseen addresses share a single bounded per-scope overflow bucket (`__overflow__`) rather than growing the table unboundedly or evicting active throttled clients. When a slot opens, the new dedicated bucket inherits the current overflow balance and refill time. This prevents a second burst before refill. The two buckets then refill independently.

### Sign-in sessions (`auth_sessions`)

Token bucket per canonicalized, scope-hashed client identity on:

- `POST /api/v1/auth/sessions/google`
- `POST /api/v1/auth/sessions/refresh`
- `POST /api/v1/auth/sessions/logout`

Defaults: capacity `30`, refill `30` tokens per minute (`tripventory.abuse-limits.auth-sessions.*`). Overrides: `TRIPVENTORY_AUTH_SESSION_IP_CAPACITY`, `TRIPVENTORY_AUTH_SESSION_IP_REFILL_PER_MINUTE`.

### Public snapshot reads (`public_snapshots`)

Token bucket per canonicalized, scope-hashed client identity on `GET` and `HEAD` `/api/v1/public/snapshots/{token}` (unknown or revoked tokens still count toward the limit before returning `404`).

Defaults: capacity `120`, refill `120` tokens per minute (`tripventory.abuse-limits.public-snapshots.*`). Overrides: `TRIPVENTORY_PUBLIC_SNAPSHOT_IP_CAPACITY`, `TRIPVENTORY_PUBLIC_SNAPSHOT_IP_REFILL_PER_MINUTE`.

### Tripventory Connect endpoints (`connect_endpoints`)

Token bucket per canonicalized, scope-hashed client identity on `POST /oauth2/register`, `POST /oauth2/token`, and `POST /mcp`.

Defaults: capacity `120`, refill `120` tokens per minute (`tripventory.abuse-limits.connect-endpoints.*`). Overrides: `TRIPVENTORY_CONNECT_IP_CAPACITY`, `TRIPVENTORY_CONNECT_IP_REFILL_PER_MINUTE`.

## Trusted ingress

When the TCP peer matches `tripventory.abuse-limits.trusted-proxies`, `AbuseLimitFilter` inspects `X-Forwarded-For` headers from right to left (bounded hop budget) and selects the rightmost valid IP literal outside `trusted-proxies` so client-prepended spoofed headers cannot bypass per-IP buckets. Direct connections from untrusted peers ignore `X-Forwarded-For` completely. Missing peer addresses fail closed into a shared `"unknown"` bucket.
