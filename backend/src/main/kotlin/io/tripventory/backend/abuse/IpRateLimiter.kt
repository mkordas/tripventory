package io.tripventory.backend.abuse

/** Rate-limit bucket namespaces; each scope maintains isolated identity hashes and cardinality caps. */
enum class AbuseLimitScope(val storageKey: String, val advisoryLockId: Int) {
    // These IDs are part of the PostgreSQL locking protocol across rolling deployments.
    // Preserve the original three IDs; never derive the key from enum declaration order.
    AUTH_SESSIONS("auth_sessions", 0),
    LIVE_IP("live_ip", 3),
    LIVE_LINK("live_link", 4),
    PUBLIC_SNAPSHOTS("public_snapshots", 1),
    CONNECT_ENDPOINTS("connect_endpoints", 2),
    DEMO_IP("demo_ip", 5),
    DEMO_CODE("demo_code", 6),
    FLIGHT_SHARE_PUBLIC("flight_share_public", 9),
    FLIGHT_SHARE_CODE("flight_share_code", 8),
    PUBLIC_WEB_API("public_web_api", 7),
    OFFLINE_MAP_IP("offline_map_ip", 17),
    OFFLINE_MAP_GLOBAL("offline_map_global", 18),
}

/**
 * Per-client token bucket contract enforced before unauthenticated and session endpoints.
 * Implementations receive pre-hashed keys only and never retain or log raw IP addresses.
 */
interface IpRateLimiter {
    /**
     * Attempts to consume one token from the bucket for ([scope], [identityHash]).
     * @return `null` when allowed, or whole seconds (`>= 1`) for the HTTP `Retry-After` header when limited.
     */
    fun tryConsume(
        scope: AbuseLimitScope,
        identityHash: String,
        limits: AbuseLimitProperties.IpBucketLimits,
    ): Long?
}
