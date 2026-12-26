package io.tripventory.motion.api.tools

import io.tripventory.connect.domain.MCP_PROTOCOL_VERSION
import io.tripventory.motion.application.authoring.MotionExternalAuthoringService
import io.tripventory.motion.application.authoring.MotionProductOwnerAuthorizer
import io.tripventory.motion.application.authoring.MotionToolDelegations
import io.tripventory.motion.application.authoring.MotionToolDelegations.Companion.MAX_BYTES
import io.tripventory.motion.application.authoring.MotionToolDelegations.Companion.PATH
import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.security.web.DefaultSecurityFilterChain
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.util.matcher.RequestMatcher
import java.net.URI
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "tripventory.motion.mcp", name = ["enabled"], havingValue = "true")
class MotionToolsConfiguration {
    @Bean
    fun motionToolDelegations(
        owners: MotionProductOwnerAuthorizer,
        clock: Clock,
        @Value("\${tripventory.motion.mcp.client-id}") clientId: String,
        @Value("\${tripventory.motion.mcp.resource}") resource: URI,
    ) = MotionToolDelegations(owners, clientId, resource, clock)

    // Terminal chain for this resource only. No session, first-party or Connect auth fallback.
    @Bean
    @Order(-20)
    fun motionToolsSecurity(
        delegations: MotionToolDelegations,
        service: MotionExternalAuthoringService,
    ): SecurityFilterChain = DefaultSecurityFilterChain(
        RequestMatcher { it.requestURI == PATH },
        MotionToolsTransport(delegations, MotionToolsRpc(service)),
    )
}

internal class MotionToolsTransport(
    private val delegations: MotionToolDelegations,
    private val rpc: MotionToolsRpc,
) : Filter {
    private val bearer = Regex("Bearer (tvm_[A-Za-z0-9_-]{43})")
    private val contentType = Regex("application/json(?: *; *charset=utf-8)?", RegexOption.IGNORE_CASE)

    override fun doFilter(request: ServletRequest, response: ServletResponse, chain: FilterChain) {
        val req = request as HttpServletRequest
        val res = response as HttpServletResponse
        res.setHeader("Cache-Control", "no-store")
        res.setHeader("X-Content-Type-Options", "nosniff")
        try {
            val status = respond(req, res)
            if (!res.isCommitted) res.status = status
        } catch (_: TooLarge) {
            res.status = 413
        } catch (_: java.nio.charset.CharacterCodingException) {
            res.status = 400
        } catch (_: Exception) {
            // Do not hand payloads, tokens, parser messages or provider errors to servlet error pages.
            res.status = 500
        }
    }

    private fun respond(req: HttpServletRequest, res: HttpServletResponse): Int {
        if (req.method != "POST") {
            res.setHeader("Allow", "POST")
            return 405
        }
        if (!req.isSecure || req.requestURL.toString() != delegations.resource.toASCIIString() ||
            req.queryString != null || req.getHeader("Origin") != null || req.getHeader("Cookie") != null ||
            req.getHeader("Sec-Fetch-Site") != null || req.getHeader("Mcp-Session-Id") != null
        ) return 403
        val type = req.single("Content-Type") ?: return 415
        if (!contentType.matches(type) || req.getHeader("Content-Encoding") != null) return 415
        if (req.contentLengthLong > MAX_BYTES) return 413
        val version = req.single("MCP-Protocol-Version")
        if (req.getHeader("MCP-Protocol-Version") != null && version != MCP_PROTOCOL_VERSION) return 400
        val token = req.single("Authorization")?.let { bearer.matchEntire(it)?.groupValues?.get(1) }
        val authorized = token?.let {
            delegations.redeem(it) {
                val bytes = req.inputStream.readNBytes(MAX_BYTES + 1)
                if (bytes.size > MAX_BYTES) throw TooLarge()
                bytes.decodeToString(throwOnInvalidSequence = true)
            }
        }
        if (authorized == null) {
            res.setHeader("WWW-Authenticate", "Bearer")
            return 401
        }
        val reply = rpc.dispatch(authorized, version) ?: return 202
        res.contentType = "application/json"
        res.status = 200
        res.outputStream.write(reply)
        return 200
    }

    private fun HttpServletRequest.single(name: String) = getHeaders(name).toList().singleOrNull()
    private class TooLarge : Exception()
}
