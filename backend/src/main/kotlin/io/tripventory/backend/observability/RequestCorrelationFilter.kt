package io.tripventory.backend.observability

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

/**
 * Adds a bounded, server-generated correlation ID to every HTTP request and its log context, and writes one
 * completion line per request (method, path without query, status, duration) under the same ID.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
class RequestCorrelationFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        // Error dispatches (e.g. forwards to /error) reuse the id of the original request, so their log lines still correlate.
        val requestId = (request.getAttribute(ATTRIBUTE) as? String) ?: run {
            val supplied = request.getHeader(HEADER)
            supplied?.takeIf(UUID_PATTERN::matches) ?: UUID.randomUUID().toString()
        }
        request.setAttribute(ATTRIBUTE, requestId)
        response.setHeader(HEADER, requestId)
        MDC.put(MDC_KEY, requestId)
        val started = System.nanoTime()
        try {
            filterChain.doFilter(request, response)
        } finally {
            // The query string is never logged: it can carry share tokens or other personal data.
            if (!request.isAsyncStarted && request.dispatcherType == jakarta.servlet.DispatcherType.REQUEST) {
                access.info(
                    "{} {} {} {}ms",
                    request.method,
                    request.requestURI,
                    response.status,
                    (System.nanoTime() - started) / 1_000_000
                )
            }
            MDC.remove(MDC_KEY)
        }
    }

    // Default skips ERROR dispatches, which would leave error-page log lines without a request id.
    override fun shouldNotFilterErrorDispatch(): Boolean = false

    companion object {
        const val HEADER = "X-Request-Id"
        const val MDC_KEY = "requestId"
        private const val ATTRIBUTE = "io.tripventory.requestId"
        private val access = LoggerFactory.getLogger("io.tripventory.access")
        private val UUID_PATTERN = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    }
}
