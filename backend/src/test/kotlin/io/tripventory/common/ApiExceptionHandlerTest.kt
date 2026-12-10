package io.tripventory.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.server.ResponseStatusException

class ApiExceptionHandlerTest {
    private val handler = ApiExceptionHandler()

    private fun request(acceptLanguage: String?) = MockHttpServletRequest().apply {
        acceptLanguage?.let { addHeader("Accept-Language", it) }
    }

    @Test
    fun `error envelope carries the request id from the correlation context`() {
        MDC.put("requestId", "11111111-1111-4111-8111-111111111111")
        try {
            assertEquals("11111111-1111-4111-8111-111111111111", handler.notFound(NotFoundException("nope"), null).properties?.get("requestId"))
        } finally { MDC.remove("requestId") }
    }

    @Test
    fun `unexpected failures hide internals and return 500`() {
        val response = handler.unexpected(IllegalStateException("secret jdbc url"), null)
        assertEquals(500, response.statusCode.value())
        assertEquals("Something went wrong on our side. Please try again later.", response.body?.detail)
        assertEquals("unexpected", response.body?.properties?.get("code"))
        assertNull(response.body?.properties?.get("reason"))
        assertNull(response.body?.properties?.get("requestId"))
        assertFalse(response.body.toString().contains("secret jdbc url"))
    }

    @Test
    fun `detail is localized by Accept-Language and the domain reason is kept separately`() {
        val problem = handler.conflict(ConflictException("This flight overlaps another activity."), request("pl-PL,pl;q=0.9,en;q=0.5"))
        assertEquals("Ta zmiana koliduje z Twoimi istniejącymi danymi.", problem.detail)
        assertEquals("conflict", problem.properties?.get("code"))
        assertEquals("This flight overlaps another activity.", problem.properties?.get("reason"))
    }

    @Test
    fun `every supported locale localizes and unsupported languages fall back to English`() {
        val details = ApiErrorMessages.SUPPORTED_LOCALES.associateWith { handler.notFound(NotFoundException("x"), request(it)).detail }
        assertEquals(7, details.values.toSet().size)
        assertEquals(details["en"], handler.notFound(NotFoundException("x"), request("ja-JP")).detail)
        assertEquals(details["en"], handler.notFound(NotFoundException("x"), request(null)).detail)
        assertEquals(details["de"], handler.notFound(NotFoundException("x"), request("de-AT;q=0.9, fr;q=0.2")).detail)
    }

    @Test
    fun `framework errors keep their status but never echo internal text`() {
        val missing = handler.unexpected(ResponseStatusException(HttpStatus.NOT_FOUND, "No static resource internal/secret-path"), request("fr"))
        assertEquals(404, missing.statusCode.value())
        assertEquals("Nous n'avons pas trouvé ce que vous cherchez.", missing.body?.detail)
        assertFalse(missing.body.toString().contains("secret-path"))

        val method = handler.unexpected(HttpRequestMethodNotSupportedException("PATCH", listOf("GET")), request("it"))
        assertEquals(405, method.statusCode.value())
        assertEquals("method_not_allowed", method.body?.properties?.get("code"))
        assertTrue(method.headers.allow.isNotEmpty())
    }

    @Test
    fun `the first supported language in preference order wins`() {
        assertEquals("pl", ApiErrorMessages.languageOf("uk-UA,uk;q=0.9,pl;q=0.8,en;q=0.5"))
        assertEquals("es", ApiErrorMessages.languageOf("es_MX, de;q=0.9"))
        assertEquals("de", ApiErrorMessages.languageOf("fr;q=0.2, de;q=0.7, it;q=2.0"))
        assertEquals("en", ApiErrorMessages.languageOf("ja, zh;q=0.8"))
    }

    @Test
    fun `library argument failures keep the localized detail but no internal reason`() {
        val enumFailure = handler.badRequest(IllegalArgumentException("No enum constant io.tripventory.aviation.FlightStatus.FOO"), request("en"))
        assertEquals("bad_request", enumFailure.properties?.get("code"))
        assertNull(enumFailure.properties?.get("reason"))
        val domain = handler.badRequest(IllegalArgumentException("End date must not be before the start date"), request("en"))
        assertEquals("End date must not be before the start date", domain.properties?.get("reason"))
    }

    @Test
    fun `too large uploads say so`() {
        val tooLarge = handler.unexpected(ResponseStatusException(HttpStatus.valueOf(413)), request("en"))
        assertEquals(413, tooLarge.statusCode.value())
        assertEquals("payload_too_large", tooLarge.body?.properties?.get("code"))
        assertEquals("This file or request is too large.", tooLarge.body?.detail)
    }

    @Test
    fun `error catalogue has the same keys in all seven locales`() {
        assertEquals(emptyList<String>(), ApiErrorMessages.catalogueErrors())
    }
}
