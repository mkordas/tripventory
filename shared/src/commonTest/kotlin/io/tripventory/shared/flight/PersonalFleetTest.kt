package io.tripventory.shared.flight

import io.tripventory.shared.domain.AircraftRarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PersonalFleetTest {
    private val catalogue = mapOf(
        "B738" to AircraftTypeInfo("B738", "Boeing 737-800", 5000, false),
        "CONC" to AircraftTypeInfo("CONC", "Concorde", 20, true)
    )

    @Test
    fun groupsByTypeAndCountsRepeatTails() {
        val fleet = PersonalFleet.build(
            listOf(FlownAircraft("b738", "sp-lwa"), FlownAircraft("B738", "SP-LWA"), FlownAircraft("B738", "SP-LWB"), FlownAircraft("B738", null)),
            catalogue
        ).single()
        assertEquals(4, fleet.flights)
        assertEquals(listOf("SP-LWA" to 2, "SP-LWB" to 1), fleet.tails)
        assertEquals(listOf("SP-LWA" to 2), fleet.repeatTails)
        assertEquals(AircraftRarity.COMMON, fleet.rarity)
    }

    @Test
    fun rarestFirstAndUnknownTypesKeepTheirCodeWithoutRarity() {
        val fleet = PersonalFleet.build(listOf(FlownAircraft("B738", null), FlownAircraft("ZZZZ", null), FlownAircraft("CONC", "G-BOAC")), catalogue)
        assertEquals(listOf("CONC", "B738", "ZZZZ"), fleet.map { it.typeCode })
        assertEquals(AircraftRarity.MYTHIC, fleet.first().rarity)
        assertNull(fleet.last().rarity)
        assertEquals("ZZZZ", fleet.last().label)
    }

    @Test
    fun flightsWithoutATypeAreIgnored() {
        assertEquals(emptyList(), PersonalFleet.build(listOf(FlownAircraft(null, "SP-LWA"), FlownAircraft(" ", null)), catalogue))
    }
}
