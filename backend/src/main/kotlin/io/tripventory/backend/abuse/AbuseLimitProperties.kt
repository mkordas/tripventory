package io.tripventory.backend.abuse

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("tripventory.abuse-limits")
data class AbuseLimitProperties(
    val aiParse: AiParseLimits = AiParseLimits(),
    val authSessions: IpBucketLimits = IpBucketLimits(capacity = 30, refillPerMinute = 30),
    val publicSnapshots: IpBucketLimits = IpBucketLimits(capacity = 120, refillPerMinute = 120),
    val connectEndpoints: IpBucketLimits = IpBucketLimits(capacity = 120, refillPerMinute = 120),
    val trustedProxies: List<String> = emptyList(),
    /** Maximum active per-IP buckets stored per scope before unseen clients share the scope's overflow bucket. */
    val maxBucketsPerScope: Int = 10_000,
    /** Deployment-wide HMAC-SHA256 secret required for per-client buckets; blank uses one conservative scope bucket. */
    val hashKey: String = "",
) {
    data class AiParseLimits(
        /** Maximum successful AI parse calls per signed-in user per UTC day. */
        val perUserDaily: Int = 100,
        /** Deployment-wide daily cap; zero disables the global cap. */
        val globalDaily: Int = 10_000,
    )

    data class IpBucketLimits(
        val capacity: Int = 30,
        val refillPerMinute: Int = 30,
    ) {
        init {
            require(capacity in 1..10_000) { "IP bucket capacity must be between 1 and 10_000" }
            require(refillPerMinute in 1..10_000) { "IP bucket refill must be between 1 and 10_000 per minute" }
        }

        fun refillInterval(): Duration = Duration.ofMinutes(1)
    }

    init {
        require(aiParse.perUserDaily in 1..100_000) { "Per-user daily AI parse quota must be between 1 and 100_000" }
        require(aiParse.globalDaily in 0..10_000_000) { "Global daily AI parse cap must be between 0 and 10_000_000" }
        require(hashKey.isBlank() || hashKey.encodeToByteArray().size >= 32) { "Abuse limit HMAC key requires at least 32 bytes" }
        require(maxBucketsPerScope in 1..1_000_000) { "Max IP buckets per scope must be between 1 and 1_000_000" }
    }

    override fun toString(): String =
        "AbuseLimitProperties(aiParse=$aiParse, authSessions=$authSessions, publicSnapshots=$publicSnapshots, " +
            "connectEndpoints=$connectEndpoints, trustedProxiesCount=${trustedProxies.size}, " +
            "maxBucketsPerScope=$maxBucketsPerScope, hashKey=${if (hashKey.isBlank()) "<unset>" else "[redacted]"})"
}
