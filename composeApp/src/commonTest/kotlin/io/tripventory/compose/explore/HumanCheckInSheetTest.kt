package io.tripventory.compose.explore

import io.tripventory.shared.domain.CheckInWhen
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HumanCheckInSheetTest {
    @Test fun todayAndUndatedNeedNoFields() {
        assertEquals(CheckInWhen.Today, buildCheckInWhen(CheckInKind.TODAY, "", "", "", ""))
        assertEquals(CheckInWhen.Undated, buildCheckInWhen(CheckInKind.UNDATED, "", "", "", ""))
    }

    @Test fun exactAndRangeParseIsoDatesAndRejectGarbage() {
        assertEquals(CheckInWhen.ExactDate(LocalDate(2024, 5, 1)), buildCheckInWhen(CheckInKind.EXACT, " 2024-05-01 ", "", "", ""))
        assertEquals(CheckInWhen.Range(LocalDate(2024, 5, 1), LocalDate(2024, 5, 9)), buildCheckInWhen(CheckInKind.RANGE, "2024-05-01", "2024-05-09", "", ""))
        assertNull(buildCheckInWhen(CheckInKind.EXACT, "2024-02-30", "", "", ""))
        assertNull(buildCheckInWhen(CheckInKind.RANGE, "2024-05-01", "", "", ""))
    }

    @Test fun monthAndYearNeedNumbers() {
        assertEquals(CheckInWhen.Month(2023, 7), buildCheckInWhen(CheckInKind.MONTH, "", "", "7", "2023"))
        assertEquals(CheckInWhen.Year(2019), buildCheckInWhen(CheckInKind.YEAR, "", "", "", "2019"))
        assertNull(buildCheckInWhen(CheckInKind.MONTH, "", "", "x", "2023"))
        assertNull(buildCheckInWhen(CheckInKind.YEAR, "", "", "", ""))
    }
}
