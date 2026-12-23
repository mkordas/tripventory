# Abuse limits (TV-1006)

Tripventory applies durable AI parse quotas in PostgreSQL and process-local per-IP token buckets on unauthenticated entry points. Over-limit responses use HTTP `429 Too Many Requests` with a `Retry-After` header (seconds). Problem responses follow the shared envelope (`code`, localized `detail`, optional `reason`, `requestId`).

## AI travel-text parsing

- **Per user:** `tripventory.abuse-limits.ai-parse.per-user-daily` (default `100`) successful `POST /api/v1/proposals/travel-text` calls per UTC calendar day, stored in `ai_parse_user_daily`.
- **Global:** `tripventory.abuse-limits.ai-parse.global-daily` (default `10000`; `0` disables the cap) across all users in `ai_parse_global_daily`. When exhausted, parsing is unavailable until the next UTC day: `GET /api/v1/proposals/travel-text/status` reports `available: false`, and parse attempts return `503` with `code: ai_parse_global_limit`.
- Per-user exhaustion returns `429` / `too_many_requests` with `Retry-After` until the next UTC midnight.

Environment overrides: `TRIPVENTORY_AI_PARSE_USER_DAILY`, `TRIPVENTORY_AI_PARSE_GLOBAL_DAILY`.

## Travel Story audio & reconstruction quotas (TV-1187)

Chunked long voice recordings consume dedicated **audio-minute** quotas, never the AI parse quota per internal chunk. One logical story reconstruction consumes one story-parse call when explicitly requested by the user.

- **Audio seconds per user per UTC day:** `tripventory.abuse-limits.story-audio.per-user-daily-seconds` (default `3600`, i.e., 60 min/day), stored in `story_audio_quota_user_daily`.
- **Audio seconds global per UTC day:** `tripventory.abuse-limits.story-audio.global-daily-seconds` (default `360000`, `0` disables the cap), stored in `story_audio_quota_global_daily`.
- When either limit is reached, uploading a chunk returns `429` (user) or `503` (global) with `Retry-After` and preserves the existing draft and transcript without losing any previously transcribed audio.
- Environment overrides: `TRIPVENTORY_STORY_AUDIO_USER_DAILY_SECONDS`, `TRIPVENTORY_STORY_AUDIO_GLOBAL_DAILY_SECONDS`.

## Sign-in sessions

Token bucket per client identity (hashed; addresses are not logged) on:

- `POST /api/v1/auth/sessions/google`
- `POST /api/v1/auth/sessions/refresh`
- `POST /api/v1/auth/sessions/logout`

Defaults: capacity `30`, refill `30` tokens per minute (`tripventory.abuse-limits.auth-sessions.*`). Overrides: `TRIPVENTORY_AUTH_SESSION_IP_CAPACITY`, `TRIPVENTORY_AUTH_SESSION_IP_REFILL_PER_MINUTE`.

## Public snapshot reads

Token bucket per client identity on `GET /api/v1/public/snapshots/{token}` (unknown or revoked tokens still count toward the limit before returning `404`).

Defaults: capacity `120`, refill `120` per minute (`tripventory.abuse-limits.public-snapshots.*`). Overrides: `TRIPVENTORY_PUBLIC_SNAPSHOT_IP_CAPACITY`, `TRIPVENTORY_PUBLIC_SNAPSHOT_IP_REFILL_PER_MINUTE`.

## Trusted ingress

When the TCP peer matches `tripventory.abuse-limits.trusted-proxies`, the first `X-Forwarded-For` hop is used as the client identity for IP buckets. Tokens, share link paths, and request bodies are never logged.