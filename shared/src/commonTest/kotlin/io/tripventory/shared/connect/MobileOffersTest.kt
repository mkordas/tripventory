package io.tripventory.shared.connect

import kotlin.test.*

class MobileOffersTest {
    private val offer = MobileOffer("AIRALO", "TEST", setOf("UGA", "RWA"), "https://airalo.example/test",
        5, 7, true, 5900, "PLN", 2, 10, 20, 30, 40)
    private val request = listOf(DataRequest("UGA", 3, 2), DataRequest("RWA", 3, 2))

    @Test fun regionalPlanOnlyWhenValid() {
        fun compare(now: Long, product: MobileOffer = offer) =
            compareMobilePlans(request, listOf(product), now, hotspot = true, fewest = false)
        assertEquals(5900L, compare(0).totalMinor)
        assertNull(compare(10).totalMinor)
        assertEquals(2, compare(20).gaps.size)
        assertEquals(1, compare(0, offer.copy(gb = 3)).gaps.size)
        assertEquals(2, compare(0, offer.copy(hotspot = null)).gaps.size)
        assertEquals(2, compare(0, offer.copy(gb = null, days = null)).gaps.size)
    }
}
