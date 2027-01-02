package io.tripventory.backend.abuse

import io.tripventory.common.ApiExceptionHandler
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.Ordered
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import tools.jackson.databind.ObjectMapper

@Configuration
@EnableConfigurationProperties(AbuseLimitProperties::class)
class AbuseLimitConfiguration {
    @Bean
    @Profile("!geonames-import")
    fun ipRateLimiter(
        jdbc: JdbcTemplate,
        transactionManager: PlatformTransactionManager,
        properties: AbuseLimitProperties,
    ): JdbcIpRateLimiter {
        if (properties.hashKey.isBlank()) {
            LoggerFactory.getLogger(AbuseLimitConfiguration::class.java).warn(
                "Abuse limit HMAC key is not configured; using a shared scope-wide limit without persisting address-derived identifiers. Configure the same deployment secret on every replica before public use.",
            )
        }
        return JdbcIpRateLimiter(jdbc, transactionManager, properties)
    }

    @Bean
    @Profile("!geonames-import")
    fun abuseLimitFilterRegistration(
        properties: AbuseLimitProperties,
        limiter: IpRateLimiter,
        problems: ApiExceptionHandler,
        objectMapper: ObjectMapper,
    ): FilterRegistrationBean<AbuseLimitFilter> =
        FilterRegistrationBean(AbuseLimitFilter(properties, limiter, problems, objectMapper)).apply {
            order = Ordered.HIGHEST_PRECEDENCE + 30
            addUrlPatterns("/api/v1/public/live", "/api/v1/public/travel-together", "/api/v1/auth/sessions/*", "/api/v1/public/snapshots/*", "/oauth2/register", "/oauth2/token", "/mcp")
        }
}
