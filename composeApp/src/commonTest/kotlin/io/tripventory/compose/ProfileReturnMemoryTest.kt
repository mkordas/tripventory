package io.tripventory.compose

import io.tripventory.shared.domain.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProfileReturnMemoryTest {
    @Test
    fun remembersAndConsumesCountryAndEntityOrigins() {
        val memory = ProfileReturnMemory()
        memory.rememberCountryOrigin(AppRoute.Achievements)
        assertEquals(AppRoute.Achievements, memory.consumeCountryBack())
        assertNull(memory.consumeCountryBack())

        memory.rememberEntityOrigin(AppRoute.Overview)
        assertEquals(AppRoute.Overview, memory.consumeEntityBack())
        assertNull(memory.consumeEntityBack())
    }

    @Test
    fun ignoresSelfTransitionsAndClearsOnUnrelatedRoute() {
        val memory = ProfileReturnMemory()
        memory.rememberCountryOrigin(AppRoute.Achievements)
        memory.rememberCountryOrigin(AppRoute.CountryProfile("JPN"))
        memory.onRouteChanged(AppRoute.CountryProfile("JPN"))
        assertEquals(AppRoute.Achievements, memory.consumeCountryBack())

        memory.rememberEntityOrigin(AppRoute.Achievements)
        memory.onRouteChanged(AppRoute.Flights)
        assertNull(memory.consumeEntityBack())
    }
}
