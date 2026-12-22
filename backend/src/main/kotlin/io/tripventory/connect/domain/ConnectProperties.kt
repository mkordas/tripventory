package io.tripventory.connect.domain

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("tripventory.connect")
data class ConnectProperties(
    val enabled: Boolean = true,
    val issuerUrl: String = "https://api.tripventory.app",
    val resourceUrl: String = "https://api.tripventory.app/mcp",
    val webBaseUrl: String = "https://tripventory.app",
    val accessTokenTtl: Duration = Duration.ofMinutes(15),
    val refreshTokenTtl: Duration = Duration.ofDays(30),
    val authCodeTtl: Duration = Duration.ofMinutes(5),
    val confirmationTtl: Duration = Duration.ofMinutes(10),
    val dcrEnabled: Boolean = true,
    val cimdEnabled: Boolean = true,
    val allowLoopbackRedirects: Boolean = false,
    val maxActiveConnectionsPerUser: Int = 25,
    val rateLimitCapacity: Int = 120,
    val rateLimitRefillPerMinute: Int = 120
) {
    fun normalizedIssuer(): String = issuerUrl.trimEnd('/')
    fun normalizedResource(): String = resourceUrl.trimEnd('/')
    fun normalizedWebBase(): String = webBaseUrl.trimEnd('/')
    fun protectedResourceMetadataUrl(): String =
        "${normalizedIssuer()}/.well-known/oauth-protected-resource"
}
