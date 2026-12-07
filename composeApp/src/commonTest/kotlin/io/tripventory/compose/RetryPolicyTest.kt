package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals

class RetryPolicyTest {
    // Oracle: verbatim copy of the inline check in App, TravelDataPanel, CountryCountingSettings, WorldCountriesCard.
    private fun isRetryableForOffline(error: Throwable): Boolean {
        val statusCode = (error as? ApiCallException)?.statusCode
        return statusCode == null || statusCode == 408 || statusCode == 429 || statusCode >= 500
    }

    @Test
    fun `non-API errors are retryable (offline, timeout, serialization of transport)`() {
        assertEquals(true, isRetryableForOffline(RuntimeException("boom")))
        assertEquals(true, isRetryableForOffline(IllegalStateException()))
    }

    @Test
    fun `transient statuses are retryable`() {
        listOf(408, 429, 500, 503).forEach {
            assertEquals(true, isRetryableForOffline(ApiCallException(it, "m")), "$it")
        }
    }

    @Test
    fun `client errors are not retryable`() {
        listOf(400, 401, 403, 404, 409, 422).forEach {
            assertEquals(false, isRetryableForOffline(ApiCallException(it, "m")), "$it")
        }
    }
}
