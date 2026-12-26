package io.tripventory.backend.abuse

/** Rate-limit bucket namespaces; each scope maintains isolated identity hashes and cardinality caps. */
enum class AbuseLimitScope(val storageKey: String) {
    AUTH_SESSIONS("auth_sessions"),
    LIVE_IP("live_ip"),
    LIVE_LINK("live_link"),
    PUBLIC_SNAPSHOTS("public_snapshots"),
    CONNECT_ENDPOINTS("connect_endpoints"),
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
