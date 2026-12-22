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
    }
}