package io.tripventory.backend.config

import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.security.ConnectBearerAuthenticationFilter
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
    fun localApiSecurity(
        http: HttpSecurity,
        connectOAuth: ConnectOAuthService,
        connectProperties: ConnectProperties,
        objectMapper: ObjectMapper
    ): SecurityFilterChain {
        val connectFilter = ConnectBearerAuthenticationFilter(connectOAuth, connectProperties, objectMapper)
        http
            .csrf { it.disable() }
            .addFilterBefore(connectFilter, BearerTokenAuthenticationFilter::class.java)
            .authorizeHttpRequests { it.anyRequest().permitAll() }
        return http.build()
    }

    @Bean
    @Order(0)
    @Profile("!local & !geonames-import")
    fun productionApiSecurity(
        http: HttpSecurity,
        sessions: FirstPartySessionService,
        connectOAuth: ConnectOAuthService,
        connectProperties: ConnectProperties,
        objectMapper: ObjectMapper
    ): SecurityFilterChain {
        val connectFilter = ConnectBearerAuthenticationFilter(connectOAuth, connectProperties, objectMapper)
        val sessionFilter = FirstPartySessionAuthenticationFilter(sessions, objectMapper)
        http
            .cors(Customizer.withDefaults())
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .addFilterBefore(connectFilter, BearerTokenAuthenticationFilter::class.java)
            .addFilterBefore(sessionFilter, BearerTokenAuthenticationFilter::class.java)
            .authorizeHttpRequests {
                // Provider messages carry an independent MAC over the complete body and a bounded timestamp.
                it.requestMatchers(HttpMethod.POST, "/internal/flight-pulse/signal").permitAll()
                it.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                it.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                it.requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/auth/sessions/google",
                    "/api/v1/auth/sessions/refresh",
                    "/api/v1/auth/sessions/logout"
                ).permitAll()
                it.requestMatchers(HttpMethod.GET, "/api/v1/public/snapshots/**", "/api/v1/public/live").permitAll()
                it.requestMatchers(HttpMethod.GET, "/f/**", "/api/v1/public/flights/**").permitAll()
                it.requestMatchers(HttpMethod.GET, "/api/v1/offline-maps/countries/*/*.pack").permitAll()
                it.requestMatchers(HttpMethod.HEAD, "/f/**", "/api/v1/public/flights/**").permitAll()
                it.requestMatchers(HttpMethod.POST, "/api/v1/public/flights/*/guest-join").permitAll()
                it.requestMatchers(HttpMethod.DELETE, "/api/v1/public/flights/*/guest-join").permitAll()
                it.requestMatchers(
                    HttpMethod.POST,
                    "/api/v1/public/compare-invitations",
                    "/api/v1/public/compare-invitations/resolve",
                    "/api/v1/public/compare-invitations/status",
                    "/api/v1/public/compare-invitations/revoke"
                ).permitAll()
                it.requestMatchers(
                    HttpMethod.GET,
                    "/.well-known/oauth-protected-resource",
                    "/.well-known/oauth-protected-resource/**",
                    "/.well-known/oauth-authorization-server",
                    "/.well-known/openid-configuration",
                    "/.well-known/assetlinks.json",
                    "/.well-known/apple-app-site-association",
                    "/oauth2/authorize"
                ).permitAll()
                it.requestMatchers(
                    HttpMethod.POST,
                    "/oauth2/register",
                    "/oauth2/token",
                    "/oauth2/revoke"
                ).permitAll()
                it.requestMatchers(HttpMethod.GET, "/mcp").permitAll()
                it.requestMatchers(HttpMethod.DELETE, "/mcp").permitAll()
                it.requestMatchers(
                    HttpMethod.GET,
                    "/", "/pl", "/pl/",
                    "/robots.txt", "/sitemap.xml", "/sitemap-*.xml",
                    "/public-assets/**",
                    "/api/v1/public/web/**",
                    "/explore", "/pl/explore",
                    "/places", "/places/**", "/pl/places", "/pl/places/**",
                    "/countries", "/countries/**", "/pl/countries", "/pl/countries/**",
                    "/continents/**", "/pl/continents/**",
                    "/collections", "/collections/**", "/pl/collections", "/pl/collections/**",
                    "/airports", "/airports/**", "/pl/airports", "/pl/airports/**",
                    "/airlines", "/airlines/**", "/pl/airlines", "/pl/airlines/**",
                    "/aircraft", "/aircraft/**", "/pl/aircraft", "/pl/aircraft/**",
                    "/achievements", "/achievements/**", "/pl/achievements", "/pl/achievements/**",
                    "/visited-countries", "/pl/visited-countries",
                    "/country-counter", "/travel-map", "/pl/mapa-krajow",
                    "/fingerprint", "/pl/fingerprint",
                    "/travel-card", "/pl/travel-card",
                    "/compare", "/pl/compare",
                    "/where-next", "/pl/where-next",
                    "/travel-personality", "/pl/travel-personality",
                    "/tools", "/pl/tools",
                    "/flight-distance", "/pl/flight-distance",
                    "/flight-map", "/pl/flight-map",
                    "/travel-bingo", "/pl/travel-bingo",
                    "/bucket-list", "/pl/bucket-list",
                    "/nearby", "/pl/nearby",
                    "/quiz/**", "/pl/quiz/**",
                    "/features", "/features/**", "/pl/features", "/pl/features/**",
                    "/methodology", "/pl/methodology",
                    "/about", "/pl/about",
                    "/help", "/pl/help",
                    "/download", "/pl/download",
                    "/changelog", "/pl/changelog",
                    "/privacy", "/pl/privacy",
                    "/terms", "/pl/terms",
                    "/demo", "/pl/demo",
                    "/search", "/pl/search",
                    "/s/**", "/pl/s/**",
                    "/trips/**", "/pl/trips/**",
                    "/u/**", "/pl/u/**"
                ).permitAll()
                it.requestMatchers(HttpMethod.HEAD, "/robots.txt", "/sitemap.xml", "/sitemap-*.xml", "/public-assets/**").permitAll()
                it.anyRequest().authenticated()
            }
            .oauth2ResourceServer { it.jwt(Customizer.withDefaults()) }
        return http.build()
    }
}
