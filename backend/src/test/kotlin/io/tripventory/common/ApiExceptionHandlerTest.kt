package io.tripventory.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.slf4j.MDC

class ApiExceptionHandlerTest {
    private val handler = ApiExceptionHandler()

    @Test
    fun `error envelope carries the request id from the correlation context`() {
        MDC.put("requestId", "11111111-1111-4111-8111-111111111111")
        try {
            assertEquals("11111111-1111-4111-8111-111111111111", handler.notFound(NotFoundException("nope")).properties?.get("requestId"))
        } finally { MDC.remove("requestId") }
    }

    @Test
    fun `unexpected failures hide internals and return 500`() {
        val response = handler.unexpected(IllegalStateException("secret jdbc url"))
        assertEquals(500, response.statusCode.value())
        assertEquals("Unexpected server error", response.body?.detail)
        assertNull(response.body?.properties?.get("requestId"))
    }
}
