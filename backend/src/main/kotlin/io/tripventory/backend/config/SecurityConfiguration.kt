package io.tripventory.backend.config

import io.tripventory.identity.application.FirstPartySessionService
import io.tripventory.identity.security.FirstPartySessionAuthenticationFilter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import tools.jackson.databind.ObjectMapper

@Configuration
@EnableMethodSecurity
class SecurityConfiguration {
    @Bean
    @Order(0)
    @Profile("local")
    fun localApiSecurity(http: HttpSecurity): SecurityFilterChain {
        http
            .csrf { it.disable() }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
        return http.build()
    }

    @Bean
    @Order(0)
    @Profile("!local & !geonames-import")
    fun productionApiSecurity(
        http: HttpSecurity,
        sessions: FirstPartySessionService,
        objectMapper: ObjectMapper
    ): SecurityFilterChain {
        val sessionFilter = FirstPartySessionAuthenticationFilter(sessions, objectMapper)
        http
            .cors(Customizer.withDefaults())
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .addFilterBefore(sessionFilter, BearerTokenAuthenticationFilter::class.java)
            .authorizeHttpRequests {
                it.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                it.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                it.requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/auth/sessions/google",
                    "/api/v1/auth/sessions/refresh",
                    "/api/v1/auth/sessions/logout"
                ).permitAll()
                it.requestMatchers(HttpMethod.GET, "/api/v1/public/snapshots/**").permitAll()
                it.anyRequest().authenticated()
            }
            .oauth2ResourceServer { it.jwt(Customizer.withDefaults()) }
        return http.build()
    }
}
