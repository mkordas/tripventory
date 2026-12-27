package io.tripventory.identity.demo

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpServletResponseWrapper
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URI
import java.util.UUID

internal class DemoAuthentication(val userId: UUID) : AbstractAuthenticationToken(listOf(SimpleGrantedAuthority("ROLE_USER"))) {
    init { isAuthenticated = true }
    override fun getPrincipal() = userId
    override fun getCredentials(): Any? = null
}

internal fun HttpServletRequest.demoCookie() = cookies.orEmpty().filter { it.name == DemoSessions.COOKIE }.singleOrNull()?.value
internal fun HttpServletRequest.singleHeader(name: String) = getHeaders(name).toList().singleOrNull()
private fun HttpServletRequest.demoMarker() = singleHeader("Authorization") == "Bearer ${DemoSessions.BROWSER_MODE}"

@Configuration
@Profile("!geonames-import")
class DemoBrowserSecurity {
    @Bean
    @Order(-100)
    fun demoBrowserChain(http: HttpSecurity, sessions: DemoSessions): SecurityFilterChain {
        http.securityMatcher(RequestMatcher { it.servletPath.startsWith(DemoSessions.BASE) || it.demoMarker() })
            .csrf { it.disable() } // The filter checks the configured HTTPS Origin on every unsafe method.
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .addFilterBefore(DemoBrowserFilter(sessions), AnonymousAuthenticationFilter::class.java)
            .authorizeHttpRequests {
                it.requestMatchers(DemoSessions.BASE, DemoSessions.BASE + "/**").permitAll()
                it.anyRequest().authenticated()
            }
        return http.build()
    }
}

internal class DemoBrowserFilter(private val sessions: DemoSessions) : OncePerRequestFilter() {
    private val historyResources = setOf(
        "achievements", "activities", "aircraft-types", "airports", "collections", "countries", "dashboard", "entities",
        "explore", "flights", "imports", "journeys", "logbook", "places", "proposals", "road-trips",
        "sights", "stories", "visits",
    )
    private val accountResources = setOf("account/profile", "account/travel-context", "account/memories", "settings/traveller", "sync/mutations")

    override fun doFilterInternal(req: HttpServletRequest, res: HttpServletResponse, chain: FilterChain) {
        res.setHeader("Cache-Control", "no-store")
        val path = req.servletPath
        if (path == DemoSessions.BASE && req.method == "GET" && sessions.origin.isEmpty()) {
            chain.doFilter(req, res)
            return
        }
        val authority = sessions.origin.takeIf(String::isNotEmpty)?.let { URI(it).rawAuthority }
        val https = req.isSecure || (req.remoteAddr in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1") &&
            req.singleHeader("X-Forwarded-Proto") == "https")
        if (!https || authority == null || !authority.equals(req.singleHeader("Host"), ignoreCase = true)) {
            res.status = 404
            return
        }
        if (req.method !in setOf("GET", "HEAD") && req.singleHeader("Origin") != sessions.origin) {
            res.status = 403
            return
        }
        if (path == DemoSessions.BASE || path.startsWith(DemoSessions.BASE + "/")) {
            if (req.getHeader("Authorization") != null || (req.method == "POST" && req.singleHeader("X-Tripventory-Session") != "1")) {
                res.status = 403
                return
            }
        } else {
            val userId = sessions.resolve(req.demoCookie())
            if (userId == null) {
                res.status = 401
                return
            }
            val resource = path.removePrefix("/api/v1/")
            if (!path.startsWith("/api/v1/") || !(resource.substringBefore('/') in historyResources ||
                    accountResources.any { resource == it || resource.startsWith("$it/") })) {
                res.status = 403
                return
            }
            SecurityContextHolder.getContext().authentication = DemoAuthentication(userId)
        }
        chain.doFilter(req, object : HttpServletResponseWrapper(res) {
            override fun setHeader(name: String, value: String?) {
                super.setHeader(name, if (name.equals("Cache-Control", true)) "no-store" else value)
            }
            override fun addHeader(name: String, value: String?) {
                if (name.equals("Cache-Control", true)) super.setHeader(name, "no-store")
                else super.addHeader(name, value)
            }
        })
    }
}
