package io.tripventory.backend.observability

import jakarta.servlet.FilterChain
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class RequestCorrelationFilterTest {
    private val filter = RequestCorrelationFilter()

    @Test
    fun mdcIsClearedWhenTheChainThrows() {
        val request = MockHttpServletRequest("GET", "/x").apply { addHeader("X-Request-Id", "3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b") }
        val chain = FilterChain { _, _ -> throw IllegalStateException("boom") }

        assertThrows(IllegalStateException::class.java) { filter.doFilter(request, MockHttpServletResponse(), chain) }

        assertNull(MDC.get(RequestCorrelationFilter.MDC_KEY))
    }

    @Test
    fun mdcIsClearedAfterANormalRequestAndTheNextRequestGetsItsOwnId() {
        val first = MockHttpServletResponse()
        filter.doFilter(MockHttpServletRequest("GET", "/a"), first, FilterChain { _, _ -> })
        assertNull(MDC.get(RequestCorrelationFilter.MDC_KEY))

        val second = MockHttpServletResponse()
        filter.doFilter(MockHttpServletRequest("GET", "/b"), second, FilterChain { _, _ -> })

        assertNotEquals(first.getHeader(RequestCorrelationFilter.HEADER), second.getHeader(RequestCorrelationFilter.HEADER))
        assertNull(MDC.get(RequestCorrelationFilter.MDC_KEY))
    }
}
