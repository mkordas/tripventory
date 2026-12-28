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
private fun HttpServletRequest.hasDemoChannel() = getHeaders("Authorization").asSequence().any {
    it.startsWith("Bearer ${DemoSessions.BROWSER_MODE}", ignoreCase = true)
}
private fun HttpServletRequest.demoBinding(): UUID? {
    val prefix = "Bearer ${DemoSessions.BROWSER_MODE}."
    val header = singleHeader("Authorization") ?: return null
    if (!header.startsWith(prefix)) return null
    val binding = header.removePrefix(prefix)
    return runCatching { UUID.fromString(binding) }.getOrNull()?.takeIf { it.toString() == binding }
}

internal fun isDemoAuthentication(): Boolean =
    SecurityContextHolder.getContext().authentication is DemoAuthentication

/** Reviewed display/history routes only. Unknown future routes and provider/import/share/credential lanes are denied. */
internal object DemoHistoryRoutes {
    private const val UUID_PATH = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private const val AIRPORT_IDENT = "[A-Z0-9]{2,8}|[A-Z]{2}-[0-9]{1,8}|$UUID_PATH"
    private const val SLUG = "[a-z0-9][a-z0-9._-]{0,119}"
    private val reads = setOf(
        "achievements", "achievements/marginalia", "activities/trash", "aircraft-types",
        "airports", "airports/snapshot", "airports/directory", "airports/lost-to-time",
        "collections", "collections/last-members",
        "countries", "countries/reasons", "countries/flight-reasons", "countries/airport-contacts",
        "dashboard/summary", "dashboard/overview-stats", "dashboard/rarest-finds", "dashboard/analytics", "dashboard/analytics/items",
        "entities", "explore/state", "explore/state/history", "explore/candidate-preview",
        "explore/candidate-preview/pilot-access", "explore/candidate-preview/approved-scores", "explore/editorial-sights",
        "flights", "flights/date-only", "flights/timeline", "flights/statistics", "flights/quality-inbox", "flights/discovery-prompts",
        "journeys", "logbook", "logbook/on-this-day", "places", "places/snapshot", "places/city-equivalents",
        "places/experience-calendar", "places/experience-coverage", "road-trips",
        "sights/top-1000", "sights/top-1000/progress", "sights/unesco", "sights/achievement-elevations",
        "visits", "visits/timeline", "stories/drafts/active",
        "account/profile", "account/travel-context", "account/memories", "settings/traveller",
        "stories/status", "proposals/travel-text/status",
    )
    private val readPatterns = listOf(
        "airports/(?:$AIRPORT_IDENT)", "airports/[A-Z0-9]{3}/knowledge",
        "airports/$UUID_PATH/connections(?:/$UUID_PATH/flights)?",
        "collections/$UUID_PATH/(?:members|receipt)", "collections/regional/[A-Z0-9_-]{1,40}",
        "entities/$UUID_PATH(?:/memory-hunt)?", "flights/$UUID_PATH(?:/(?:history|country-stay|potential))?",
        "journeys/$UUID_PATH", "road-trips/$UUID_PATH", "places/$UUID_PATH/experience",
        "sights/$UUID_PATH/achievements", "stories/drafts/$UUID_PATH",
    ).map(::Regex)
    private val posts = setOf(
        "achievements/place-impact", "collections", "collections/progress", "collections/evidence",
        "flights/manual", "flights/country-impact", "flights/potential", "flights/discovery-prompts/dismiss",
        "flights/quality-inbox/refresh", "road-trips/historical", "visits", "stories/commit", "stories/drafts",
        "sync/mutations", "account/travel-context/bases", "account/travel-context/suggested-bases/dismiss",
    )
    private val postPatterns = listOf(
        "activities/$UUID_PATH/restore", "journeys/$UUID_PATH/restore",
        "explore/want/$UUID_PATH/(?:fulfilment|undo)",
        "flights/quality-inbox/$UUID_PATH/(?:resolve|dismiss|reopen)",
    ).map(::Regex)
    private val puts = setOf("account/profile", "settings/traveller", "countries/preferences", "account/travel-context/birth")
    private val putPatterns = listOf(
        "journeys/$UUID_PATH", "road-trips/$UUID_PATH/historical", "flights/$UUID_PATH/country-stay",
        "collections/$UUID_PATH/members/$UUID_PATH", "explore/want/$UUID_PATH",
        "sights/$UUID_PATH/achievements/$SLUG/confirmation", "stories/drafts/$UUID_PATH",
    ).map(::Regex)
    private val patchPatterns = listOf("flights/$UUID_PATH", "visits/$UUID_PATH").map(::Regex)
    private val deletePatterns = listOf(
        "flights/$UUID_PATH", "journeys/$UUID_PATH", "road-trips/$UUID_PATH", "visits/$UUID_PATH",
        "collections/$UUID_PATH/members/$UUID_PATH", "explore/want/$UUID_PATH(?:/history)?",
        "sights/$UUID_PATH/achievements/$SLUG/confirmation", "stories/drafts/$UUID_PATH",
        "account/travel-context/bases/$UUID_PATH",
    ).map(::Regex)
    fun allowed(method: String, path: String, importEnabled: Boolean): Boolean {
        if (!path.startsWith("/api/v1/")) return false
        val resource = path.removePrefix("/api/v1/")
        return when (method) {
            "GET", "HEAD" -> resource in reads || readPatterns.any { it.matches(resource) }
            "POST" -> resource in posts || postPatterns.any { it.matches(resource) } ||
                (importEnabled && resource in setOf("stories/import-place", "stories/exchange/preview"))
            "PUT" -> resource in puts || putPatterns.any { it.matches(resource) }
            "PATCH" -> patchPatterns.any { it.matches(resource) }
            "DELETE" -> deletePatterns.any { it.matches(resource) }
            else -> false
        }
    }

    fun providerStatus(path: String) = path in setOf("/api/v1/stories/status", "/api/v1/proposals/travel-text/status")
}

@Configuration
@Profile("!geonames-import")
class DemoBrowserSecurity {
    @Bean
    @Order(-100)
    fun demoBrowserChain(http: HttpSecurity, sessions: DemoSessions): SecurityFilterChain {
        http.securityMatcher(RequestMatcher { it.servletPath.startsWith(DemoSessions.BASE) || it.hasDemoChannel() })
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
            val binding = req.demoBinding()
            val session = if (binding == null) null else sessions.resolve(req.demoCookie())
            if (session == null || session.browserBinding != binding) {
                res.status = 401
                return
            }
            if (!DemoHistoryRoutes.allowed(req.method, path, sessions.importEnabled)) {
                res.status = 403
                return
            }
            SecurityContextHolder.getContext().authentication = DemoAuthentication(session.userId)
            // Expose an honest unavailable status rather than advertise or invoke the configured AI provider.
            if (DemoHistoryRoutes.providerStatus(path)) {
                res.contentType = "application/json"
                res.characterEncoding = "UTF-8"
                if (req.method != "HEAD") res.writer.write("""{"available":false,"flightLookupAvailable":false}""")
                return
            }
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
