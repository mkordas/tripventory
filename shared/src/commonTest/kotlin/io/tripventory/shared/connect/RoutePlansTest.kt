package io.tripventory.shared.connect

import kotlin.test.*

class RoutePlansTest {
    private val stops = listOf(DataStop("UGA", 0, 72, 2000), DataStop("RWA", 72, 144, 2000))
    private val regional = Plan("region", setOf("UGA", "RWA"), 5000, 168, 5900, "PLN", 1, 2, 3, 4, approved = true)
    private val local = listOf(regional.copy(sku = "ug", verifiedKeys = setOf("UGA"), minor = 4900),
        regional.copy(sku = "rw", verifiedKeys = setOf("RWA"), minor = 3900))

    @Test fun onePoolAndOnePrice() {
        val best = selectPlans(stops, local + regional, 0, true)
        val baseline = selectPlans(stops, local, 0, true)
        val tiny = regional.copy(sku = "tiny", mb = 1, currency = "USD")
        assertEquals(best, selectPlans(stops, local + regional + tiny, 0, true))
        val mixed = listOf(regional.copy(sku = "a", minor = 100), regional.copy(sku = "b", minor = 50),
            regional.copy(sku = "c", currency = "USD", minor = 1))
        assertEquals(50L, selectPlans(stops, mixed, 0, true).totalMinor)
        assertEquals(5900L, best.totalMinor)
        assertEquals(2900L, baseline.totalMinor!! - best.totalMinor!!)
        assertEquals(1, best.installations)
        assertEquals(best, selectPlans(stops.reversed(), (local + regional).reversed(), 0, true))
        for (bad in listOf(regional.copy(hours = 72), regional.copy(mb = 3000))) {
            assertEquals(1, selectPlans(stops, listOf(bad), 0, true).gaps.size)
            assertEquals(baseline, selectPlans(stops, local + bad, 0, true))
        }
        assertEquals(2, selectPlans(stops, local, 0, false).gaps.size)
        assertNull(selectPlans(stops, listOf(local[0], local[1].copy(currency = "USD")), 0, true).totalMinor)
        assertEquals(2, selectPlans(stops, local, 0, true, requireHotspot = true).gaps.size)
    }

    @Test fun islandAndExpiry() {
        val island = listOf(DataStop("SABA", 1, 24, 500))
        val bad = regional.copy(verifiedKeys = setOf("NL", "NLD", "BQ", "BES", "BONAIRE"))
        assertEquals(island, selectPlans(island, listOf(bad), 0, true).gaps)
        val ok = regional.copy(verifiedKeys = setOf("SABA"))
        assertEquals(5900L, ok.current(0)?.minor)
        assertNull(assertNotNull(ok.current(1)).minor)
        assertNull(ok.current(2))
        assertNull(ok.copy(approved = false).current(0))
        val back = island + DataStop("SABA", 200, 220, 500)
        assertEquals(1, selectPlans(back, listOf(ok), 0, true).gaps.size)
    }
}
