package io.tripventory.backend.observability

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.servlet.AsyncEvent
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockAsyncContext
import jakarta.servlet.AsyncListener
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse


class RequestCorrelationAccessLineTest {
    private val filter = RequestCorrelationFilter()
    private val logger = LoggerFactory.getLogger("io.tripventory.access") as Logger
    private val appender = ListAppender<ILoggingEvent>()

    @BeforeEach
    fun attach() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    private fun access(): List<String> = appender.list.filter { it.level == Level.INFO }.map { it.formattedMessage }

    @Test
    fun escapedExceptionIsLoggedAs500() {
        val request = MockHttpServletRequest("GET", "/boom")
        val chain = FilterChain { _, _ -> throw IllegalStateException("boom") }

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException::class.java) { filter.doFilter(request, MockHttpServletResponse(), chain) }

        assertEquals(1, access().size)
        assertTrue(access().single().startsWith("GET [unmatched] 500 "), access().single())
    }

    @Test
    fun asyncRequestLogsWhenItCompletesWithItsStatus() {
        val request = MockHttpServletRequest("GET", "/async").apply { isAsyncSupported = true }
        val response = MockHttpServletResponse()
        val chain = FilterChain { req, res ->
            (req as MockHttpServletRequest).startAsync()
            (res as MockHttpServletResponse).status = 202
        }

        filter.doFilter(request, response, chain)
        assertTrue(access().isEmpty(), "no line before the async context completes")

        (request.asyncContext as MockAsyncContext).complete()

        assertEquals(1, access().size)
        assertTrue(access().single().startsWith("GET [unmatched] 202 "), access().single())
    }

    @Test
    fun restartedAsyncRequestLogsOnlyTheFinalCycleWithoutReadingTheCompletedContext() {
        val request = MockHttpServletRequest("GET", "/async").apply { isAsyncSupported = true }
        val response = MockHttpServletResponse().apply { status = 202 }
        filter.doFilter(request, response, FilterChain { req, _ ->
            (req as MockHttpServletRequest).startAsync()
        })
        val firstCycle = request.asyncContext as MockAsyncContext
        val finalResponse = MockHttpServletResponse().apply { status = 207 }
        val restarted = object : MockAsyncContext(request, finalResponse) {
            override fun getRequest(): ServletRequest = error("The completed async context cannot supply the request")
        }
        firstCycle.listeners.single().onStartAsync(AsyncEvent(restarted, request, finalResponse))

        assertTrue(access().isEmpty(), "an async restart is not request completion")
        assertEquals(1, restarted.listeners.size)
        restarted.complete()

        assertEquals(1, access().size)
        assertTrue(access().single().startsWith("GET [unmatched] 207 "), access().single())
    }

    @Test
    fun queryStringIsNeverLogged() {
        val request = MockHttpServletRequest("GET", "/p").apply { queryString = "token=secret-value" }

        filter.doFilter(request, MockHttpServletResponse(), FilterChain { _, _ -> })

        assertFalse(access().single().contains("secret-value"))
        assertTrue(access().single().startsWith("GET [unmatched] 200 "))
    }

    @Test
    fun asyncContextCompletedBeforeListenerAttachLogsImmediately() {
        val request = MockHttpServletRequest("GET", "/race").apply { isAsyncSupported = true }
        val response = MockHttpServletResponse()
        val completed = object : MockAsyncContext(request, response) {
            override fun addListener(listener: AsyncListener, request: ServletRequest, response: ServletResponse) {
                throw IllegalStateException("already completed")
            }
        }
        val chain = FilterChain { req, _ ->
            (req as MockHttpServletRequest).setAsyncContext(completed)
            req.setAsyncStarted(true)
        }

        filter.doFilter(request, response, chain)

        assertEquals(1, access().size)
        assertTrue(access().single().startsWith("GET [unmatched] 200 "), access().single())
    }
}
