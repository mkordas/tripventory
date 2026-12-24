package io.tripventory.backend.observability

import io.tripventory.telemetry.api.FunnelTelemetryController
import jakarta.servlet.AsyncEvent
import jakarta.servlet.AsyncListener
import jakarta.servlet.DispatcherType
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerMapping
import java.util.UUID

/**
 * Adds a bounded, server-generated correlation ID to every HTTP request and its log context, and writes one
 * completion line per request (method, redacted path without query, status, duration) under the same ID.
 * Async requests log when the async context completes. Error dispatches and async dispatches reuse the request's ID.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
class RequestCorrelationFilter : OncePerRequestFilter() {
    /** Anonymous funnel telemetry must never receive correlation IDs or per-request access log lines (TV-716/TV-717). */
    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.servletPath == FunnelTelemetryController.INGEST_PATH

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val requestId = (request.getAttribute(ATTRIBUTE) as? String) ?: run {
            val supplied = request.getHeader(HEADER)
            supplied?.takeIf(UUID_PATTERN::matches) ?: UUID.randomUUID().toString()
        }
        request.setAttribute(ATTRIBUTE, requestId)
        response.setHeader(HEADER, requestId)
        MDC.put(MDC_KEY, requestId)
        val started = System.nanoTime()
        var failure: Throwable? = null
        try {
            filterChain.doFilter(request, response)
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            if (request.dispatcherType == DispatcherType.REQUEST) {
                if (request.isAsyncStarted) {
                    // The async context can complete before this line runs; then no listener can fire, so log now.
                    val attached = runCatching {
                        request.asyncContext.addListener(AccessLogListener(requestId, request, response, started), request, response)
                    }
                    if (attached.isFailure) {
                        logAccess(requestId, request, response.status, failure, started)
                    }
                } else {
                    logAccess(requestId, request, response.status, failure, started)
                }
            }
            MDC.remove(MDC_KEY)
        }
    }

    // Default skips ERROR and ASYNC dispatches, which would leave their log lines without a request id.
    override fun shouldNotFilterErrorDispatch(): Boolean = false

    override fun shouldNotFilterAsyncDispatch(): Boolean = false

    private class AccessLogListener(
        private val requestId: String,
        private val request: HttpServletRequest,
        private val response: HttpServletResponse,
        private val started: Long
    ) : AsyncListener {
        override fun onComplete(event: AsyncEvent) {
            val completedRequest = (event.suppliedRequest as? HttpServletRequest) ?: request
            val completed = (event.suppliedResponse as? HttpServletResponse) ?: response
            logAccess(requestId, completedRequest, completed.status, null, started)
        }

        override fun onTimeout(event: AsyncEvent) = Unit
        override fun onError(event: AsyncEvent) = Unit
        override fun onStartAsync(event: AsyncEvent) {
            // A redispatch may call startAsync again, which retires the previous cycle's listeners.
            event.asyncContext.addListener(this, event.suppliedRequest ?: request, event.suppliedResponse ?: response)
        }
    }

    companion object {
        const val HEADER = "X-Request-Id"
        const val MDC_KEY = "requestId"
        private const val ATTRIBUTE = "io.tripventory.requestId"
        private val access = LoggerFactory.getLogger("io.tripventory.access")
        private val UUID_PATTERN = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

        /**
         * The query string is never logged. A matched route is logged by its template (for example /test/snap/{token}),
         * which is code and carries no request value. An unmatched path is logged as [unmatched]. An escaped exception
         * is logged as 500.
         */
        private fun logAccess(requestId: String, request: HttpServletRequest, status: Int, failure: Throwable?, started: Long) {
            // A 404 has no application route: its best pattern is the catch-all "/**". An unmatched path is not logged,
            // because a denylist cannot recognise every value a client may put in it.
            val route = (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) as? String)
                ?.takeIf { status != 404 }
            val path = route ?: "[unmatched]"
            val effectiveStatus = if (failure != null && status < 500) 500 else status
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            MDC.put(MDC_KEY, requestId)
            try {
                access.info("{} {} {} {}ms", request.method, path, effectiveStatus, elapsedMs)
            } finally {
                MDC.remove(MDC_KEY)
            }
        }
    }
}
