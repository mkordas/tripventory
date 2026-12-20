package io.tripventory.backend.observability

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

/** Adds a bounded, server-generated correlation ID to every HTTP request and its log context. */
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
        try {
            filterChain.doFilter(request, response)
        } finally {
            MDC.remove(MDC_KEY)
        }
    }

    // Default skips ERROR dispatches, which would leave error-page log lines without a request id.
    override fun shouldNotFilterErrorDispatch(): Boolean = false

    companion object {
        const val HEADER = "X-Request-Id"
        const val MDC_KEY = "requestId"
        private const val ATTRIBUTE = "io.tripventory.requestId"
        private val UUID_PATTERN = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    }
}
