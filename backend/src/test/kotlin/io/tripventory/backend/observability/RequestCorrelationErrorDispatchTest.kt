package io.tripventory.backend.observability

import jakarta.servlet.DispatcherType
import jakarta.servlet.FilterChain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class RequestCorrelationErrorDispatchTest {
    private val filter = RequestCorrelationFilter()

    @Test
    fun errorDispatchReusesTheOriginalRequestIdAndLogsUnderIt() {
        val request = MockHttpServletRequest("GET", "/boom")
        val first = MockHttpServletResponse()
        filter.doFilter(request, first, FilterChain { _, _ -> })
        val originalId = first.getHeader(RequestCorrelationFilter.HEADER)!!

        // Same request object, dispatched again to the error page: the filter must not mint a new id.
        request.dispatcherType = DispatcherType.ERROR
        var seenInErrorDispatch: String? = null
        val errorResponse = MockHttpServletResponse()
        filter.doFilter(request, errorResponse, FilterChain { _, _ -> seenInErrorDispatch = MDC.get(RequestCorrelationFilter.MDC_KEY) })

        assertEquals(originalId, seenInErrorDispatch)
        assertEquals(originalId, errorResponse.getHeader(RequestCorrelationFilter.HEADER))
        assertNull(MDC.get(RequestCorrelationFilter.MDC_KEY))
    }
}
