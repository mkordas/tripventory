package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class HumanCountTest {
    @Test fun millionsAndBillions() {
        assertEquals("42.3 million", HumanCount.of(42_250_000))
        assertEquals("1.2 million", HumanCount.of(1_200_000))
        assertEquals("3 million", HumanCount.of(3_000_000))
        assertEquals("1.4 billion", HumanCount.of(1_400_000_000))
    }

    @Test fun thousandsAndSmallNumbers() {
        assertEquals("850 thousand", HumanCount.of(850_000))
        assertEquals("12 thousand", HumanCount.of(12_400))
        assertEquals("2.7 thousand", HumanCount.of(2_700))
        assertEquals("950", HumanCount.of(950))
        assertEquals("0", HumanCount.of(0))
    }
}
