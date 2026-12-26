package io.tripventory.shared.domain.bcbp

import io.tripventory.shared.domain.FlightNumberInput
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.coroutines.cancellation.CancellationException

const val MAX_PASS_BYTES = 8192
const val MAX_PASS_LEGS = 8

enum class PassengerHint { NO_NAME, MATCH, OTHER_NAME, UNKNOWN }
enum class PassFailure { INVALID, UNSUPPORTED, LIMIT }

/** Unverified candidates only. An absent value stays unknown, including carrier role and airport identity. */
class PassFields(
    val origin: String? = null,
    val destination: String? = null,
    val flight: String? = null,
    val ordinal: Int? = null,
) {
    init {
        for (code in listOfNotNull(origin, destination)) require(code.length == 3 && code.all { it in 'A'..'Z' })
        require(flight == null || (flight.length in 3..7 && flight.all { it in 'A'..'Z' || it in '0'..'9' } &&
            FlightNumberInput.isFlightNumber(flight)))
        require(ordinal == null || ordinal in 1..366)
        require(origin != null || destination != null || flight != null || ordinal != null)
    }

    fun resolve(year: Int): LocalDate? {
        if (ordinal == null || year !in 1..9999) return null
        return LocalDate(year, 1, 1).plus(ordinal - 1, DateTimeUnit.DAY).takeIf { it.year == year }
    }
}

sealed interface PassResult {
    class Rejected(val reason: PassFailure) : PassResult
    class Parsed internal constructor(private val ordered: List<PassFields>, val passenger: PassengerHint) : PassResult {
        val legs get() = ordered.toList()
    }
}

/** TV-729 owns approved version/encoding checks. Consume sequentially, never retain input or log exceptions. */
abstract class BoardingPassParser {
    class Cursor internal constructor(private val bytes: ByteArray) {
        private var position = 0
        val remaining get() = bytes.size - position
        fun read(): Int {
            require(remaining > 0)
            return bytes[position++].toInt() and 255
        }
    }

    class Header(val legs: Int, val passenger: PassengerHint = PassengerHint.UNKNOWN)
    protected abstract fun header(input: Cursor): Header?
    protected abstract fun leg(input: Cursor): PassFields

    fun parse(bytes: ByteArray): PassResult {
        if (bytes.size > MAX_PASS_BYTES) return PassResult.Rejected(PassFailure.LIMIT)
        val input = Cursor(bytes)
        return try {
            require(bytes.isNotEmpty())
            val header = header(input) ?: return PassResult.Rejected(PassFailure.UNSUPPORTED)
            require(header.legs in 1..MAX_PASS_LEGS)
            val legs = List(header.legs) {
                val before = input.remaining
                leg(input).also { require(input.remaining < before) }
            }
            require(input.remaining == 0)
            PassResult.Parsed(legs, header.passenger)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PassResult.Rejected(PassFailure.INVALID)
        }
    }
}
