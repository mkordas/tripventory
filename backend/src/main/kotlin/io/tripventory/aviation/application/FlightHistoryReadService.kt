package io.tripventory.aviation.application

import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightActivity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Rows and first-recorded marks come from the same owner-scoped database snapshot.
 * Identity has already been resolved by the caller: JWT account provisioning can
 * require a write, and must not run inside this read-only transaction.
 */
@Service
class FlightHistoryReadService(
    private val selection: FlightSelectionService,
    private val firstTime: FlightFirstTimeService,
) {
    data class Timed(val flight: FlightActivity, val marks: FlightFirstTimeService.Marks?)
    data class Untimed(val flight: DateOnlyFlight, val countries: List<String>)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(userId: UUID, acceptLanguage: String?): List<Timed> {
        val flights = selection.list(userId)
        val marks = firstTime.marks(userId, flights, acceptLanguage)
        return flights.map { Timed(it, marks[it.id]) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun listDateOnly(userId: UUID, acceptLanguage: String?): List<Untimed> {
        val flights = selection.listDateOnly(userId)
        val marks = firstTime.dateOnlyCountryMarks(userId, flights.mapTo(mutableSetOf()) { it.id }, acceptLanguage)
        return flights.map { Untimed(it, marks[it.id].orEmpty()) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(userId: UUID, flightId: UUID, acceptLanguage: String?): Timed {
        val flight = selection.get(userId, flightId)
        val marks = firstTime.marks(userId, selection.list(userId), acceptLanguage)
        return Timed(flight, marks[flight.id])
    }
}
