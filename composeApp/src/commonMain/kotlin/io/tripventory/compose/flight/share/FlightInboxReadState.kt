package io.tripventory.compose.flight.share

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.plugins.ResponseException
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.shared.api.FlightShareInboxResponseDto

/** Ktor's FlightShare client throws ResponseException directly, not ApiCallException. */
internal fun isFlightShareDenial(error: Throwable): Boolean = isAuthoritativeDenial(error) ||
    (error as? ResponseException)?.response?.status?.value.let { it == 401 || it == 403 }

internal enum class FlightInboxFailure { SUPERSEDED, DENIED, RETAINED }

/** Account-lifetime in-memory read; transient failure retains it, explicit denial retires it. */
internal class FlightInboxReadState {
    var data by mutableStateOf<FlightShareInboxResponseDto?>(null)
        private set
    private var generation = 0L

    fun begin(): Long = ++generation
    fun accept(revision: Long, loaded: FlightShareInboxResponseDto): Boolean {
        if (revision != generation) return false
        data = loaded
        return true
    }

    fun fail(revision: Long, error: Throwable): FlightInboxFailure {
        if (revision != generation) return FlightInboxFailure.SUPERSEDED
        if (!isFlightShareDenial(error)) return FlightInboxFailure.RETAINED
        revoke()
        return FlightInboxFailure.DENIED
    }

    fun revoke() {
        generation++
        data = null
    }
}
