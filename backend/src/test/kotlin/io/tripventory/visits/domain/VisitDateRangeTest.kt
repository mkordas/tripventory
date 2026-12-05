package io.tripventory.visits.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.LocalDate

class VisitDateRangeTest {

    @Test
    fun `normalizes UNKNOWN precision with null start and end dates`() {
        val (start, end) = VisitDateRange.normalize(VisitDatePrecision.UNKNOWN, null, null)
        assertEquals(null, start)
        assertEquals(null, end)
    }

    @Test
    fun `rejects UNKNOWN precision when dates are supplied`() {
        assertThrows(IllegalArgumentException::class.java) {
            VisitDateRange.normalize(VisitDatePrecision.UNKNOWN, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1))
        }
    }

    @Test
    fun `rejects YEAR, MONTH, and EXACT_DAY when dates are missing`() {
        assertThrows(IllegalArgumentException::class.java) {
            VisitDateRange.normalize(VisitDatePrecision.YEAR, null, null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VisitDateRange.normalize(VisitDatePrecision.MONTH, LocalDate.of(2024, 5, 1), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VisitDateRange.normalize(VisitDatePrecision.EXACT_DAY, null, LocalDate.of(2024, 5, 1))
        }
    }

    @Test
    fun `accepts valid YEAR, MONTH, and EXACT_DAY ranges`() {
        assertEquals(
            LocalDate.of(2019, 1, 1) to LocalDate.of(2019, 12, 31),
            VisitDateRange.normalize(VisitDatePrecision.YEAR, LocalDate.of(2019, 1, 1), LocalDate.of(2019, 12, 31))
        )
        assertEquals(
            LocalDate.of(2024, 2, 1) to LocalDate.of(2024, 2, 29),
            VisitDateRange.normalize(VisitDatePrecision.MONTH, LocalDate.of(2024, 2, 1), LocalDate.of(2024, 2, 29))
        )
        assertEquals(
            LocalDate.of(2024, 7, 14) to LocalDate.of(2024, 7, 14),
            VisitDateRange.normalize(VisitDatePrecision.EXACT_DAY, LocalDate.of(2024, 7, 14), LocalDate.of(2024, 7, 14))
        )
    }
}
