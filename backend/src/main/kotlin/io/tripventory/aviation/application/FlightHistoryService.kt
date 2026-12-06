package io.tripventory.aviation.application

import io.tripventory.common.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/** One audit row of a flight; the field maps are stored JSON text so the application layer stays free of transport types. */
data class FlightHistoryRecord(
    val id: UUID,
    val source: String,
    val changedFieldsJson: String,
    val previousValuesJson: String,
    val newValuesJson: String,
    val createdAt: Instant
)

interface FlightHistoryReader {
    fun isOwnedAndNotDeleted(userId: UUID, flightId: UUID): Boolean
    fun history(userId: UUID, flightId: UUID): List<FlightHistoryRecord>
}

@Service
class FlightHistoryService(private val reader: FlightHistoryReader) {
    @Transactional(readOnly = true)
    fun history(userId: UUID, flightId: UUID): List<FlightHistoryRecord> {
        if (!reader.isOwnedAndNotDeleted(userId, flightId)) throw NotFoundException("Flight was not found")
        return reader.history(userId, flightId)
    }
}
