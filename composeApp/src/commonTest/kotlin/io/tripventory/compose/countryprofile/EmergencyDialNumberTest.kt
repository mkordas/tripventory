package io.tripventory.compose.countryprofile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmergencyDialNumberTest {
    @Test
    fun normalizesOnlySingleAsciiSpaceGroupsAndPreservesLeadingZeros() {
        assertEquals("112", dialableEmergencyNumber("112"))
        assertEquals("000", dialableEmergencyNumber("000"))
        assertEquals("9840141", dialableEmergencyNumber("984 0141"))
        assertEquals("012345678", dialableEmergencyNumber("01 23 456 78"))
    }

    @Test
    fun rejectsAmbiguousOrNonAsciiDialTargets() {
        for (number in listOf("", " ", " 112", "112 ", "984  0141", "984\t0141", "984\n0141",
            "984\u00a00141", "١١٢", "１１２", "911,919", "112 or 119", "112/119", "112-119",
            "Police: 112", "+123", "112;ext=9", "112#", "112?", "112%20", "tel:112", "112 119", "911 112", "1234 56",
            "1234567890123456", "1234 5678 9012 3456")) {
            assertNull(dialableEmergencyNumber(number), number)
        }
    }
}
