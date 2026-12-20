package io.tripventory.backend.observability

import io.tripventory.common.ApiExceptionHandler
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.SpringBootConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Profile
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Minimal web application for observability tests: the same component scan as production for the
 * observability package (filter, PII customizer), the production exception handler, and a probe controller.
 * Active only under the `correlation-probe` profile, so no other test context loads these routes or the open chain.
 * No database is used: datasource and Flyway stay unused.
 */
@SpringBootConfiguration
@Profile("correlation-probe")
@EnableAutoConfiguration
@ComponentScan(basePackageClasses = [RequestCorrelationFilter::class])
@Import(ApiExceptionHandler::class)
class CorrelationProbeApplication

@RestController
@Profile("correlation-probe")
class CorrelationProbeController {
    @GetMapping("/test/echo")
    fun echo(@RequestParam tag: String): String {
        log.info("echo tag={} owner=person@example.com", tag)
        return tag
    }

    @GetMapping("/test/snap/{token}")
    fun snap(@PathVariable token: String): String = token.length.toString()

    @GetMapping("/test/pii")
    fun pii(@RequestParam text: String): String = throw IllegalStateException(text)

    @GetMapping("/test/fail")
    fun fail(): String = throw IllegalStateException("boom for jan.kowalski@example.org")

    private companion object {
        val log = LoggerFactory.getLogger(CorrelationProbeController::class.java)
    }
}

@Configuration
@Profile("correlation-probe")
class CorrelationProbeSecurity {
    @Bean
    fun probeSecurity(http: HttpSecurity): SecurityFilterChain {
        http.csrf { it.disable() }.authorizeHttpRequests { it.anyRequest().permitAll() }
        return http.build()
    }
}
