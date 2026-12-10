package io.tripventory.compose.common

import io.tripventory.compose.ApiCallException
import io.tripventory.compose.apiCallException
import io.tripventory.shared.domain.AddFlightEvent
import io.tripventory.shared.domain.AddFlightReducer
import io.tripventory.shared.domain.AddFlightState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ErrorBannerTest {
    @Test
    fun `problem envelope gives the localized message, the domain reason and the support code`() {
        val error = apiCallException(
            409,
            """{"status":409,"detail":"Ta zmiana koliduje z Twoimi istniejącymi danymi.","code":"conflict",""" +
                """"reason":"This flight overlaps another activity.","requestId":"11111111-1111-4111-8111-111111111111"}"""
        )
        assertEquals(409, error.statusCode)
        assertEquals("Ta zmiana koliduje z Twoimi istniejącymi danymi.\nThis flight overlaps another activity.", error.message)
        assertEquals(
            UserFacingError(error.message, "11111111-1111-4111-8111-111111111111"),
            userFacingError(error, "fallback")
        )
    }

    @Test
    fun `older envelopes with only a detail still read as before`() {
        val error = apiCallException(404, """{"title":"Not Found","status":404,"detail":"Airport ZZZZ was not found"}""")
        assertEquals("Airport ZZZZ was not found", error.message)
        assertNull(error.requestId)
    }

    @Test
    fun `a body without an envelope never leaks into the banner`() {
        val error = apiCallException(502, "<html>upstream proxy at 10.0.0.7 failed</html>")
        assertEquals("", error.message)
        assertEquals(UserFacingError("Something went wrong"), userFacingError(error, "Something went wrong"))
        assertEquals(UserFacingError("Offline"), userFacingError(IllegalStateException("java.net.UnknownHostException: api"), "Offline"))
    }

    @Test
    fun `support codes that are not plain tokens are dropped`() {
        assertNull(apiCallException(500, """{"detail":"x","requestId":"<script>alert(1)</script>"}""").requestId)
        assertNull(userFacingError(ApiCallException(500, "x", requestId = " "), "f").supportCode)
    }

    @Test
    fun `flight errors keep their support code only while the same error is shown`() {
        val failed = AddFlightReducer.reduce(AddFlightState(), AddFlightEvent.OperationFailed("Conflict", "abc-123"))
        assertEquals("abc-123", failed.errorSupportCode)
        assertEquals("abc-123", AddFlightReducer.reduce(failed, AddFlightEvent.FlightsLoaded(emptyList())).errorSupportCode)
        assertNull(AddFlightReducer.reduce(failed, AddFlightEvent.DismissMessage).errorSupportCode)
        assertNull(AddFlightReducer.reduce(failed, AddFlightEvent.SearchFailed("Conflict")).errorSupportCode)
        assertNull(AddFlightReducer.reduce(failed, AddFlightEvent.OperationFailed("Other")).errorSupportCode)
    }
}
