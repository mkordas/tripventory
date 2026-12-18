package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals

class AirportWorldSetsTest {
    private fun ap(iata: String, pax: Long? = null, lat: Double? = null, traits: List<String> = emptyList(), vaulted: Boolean = false, status: String = "ACTIVE") =
        AirportSnapshotEntryDto(geoEntityId = "id-$iata", iataCode = iata, name = iata, latitude = lat, lifecycleStatus = if (vaulted) "CLOSED" else status,
            annualPassengers = pax, isVaulted = vaulted, aviationTraits = traits)

    @Test
    fun megaHubsAreTheTopThirtyByPassengersAndIgnoreUnknownFigures() {
        val airports = (1..35).map { ap("A%02d".format(it), pax = it * 1_000_000L) } + ap("NOP")
        val members = AirportWorldSets.members(AirportWorldSet.MEGA_HUBS, airports)
        assertEquals(30, members.size)
        assertEquals("A35", members.first().iataCode)
        assertEquals("A06", members.last().iataCode)
    }

    @Test
    fun extremePolarAndVaultedSetsFollowTheirRules() {
        val airports = listOf(
            ap("LUA", traits = listOf("SPECIAL_APPROACH")), ap("SAB", traits = listOf("SHORT_RUNWAY")), ap("DNR", traits = listOf("HIGH_ELEVATION")),
            ap("LYR", lat = 78.2), ap("TOS", lat = 69.7), ap("OSL", lat = 60.2), ap("HKG", vaulted = true, lat = 22.3)
        )
        assertEquals(listOf("LUA", "SAB"), AirportWorldSets.members(AirportWorldSet.EXTREME_APPROACHES_STOL, airports).map { it.iataCode })
        assertEquals(listOf("LYR", "TOS"), AirportWorldSets.members(AirportWorldSet.POLAR_RUNWAYS, airports).map { it.iataCode })
        assertEquals(listOf("HKG"), AirportWorldSets.members(AirportWorldSet.VAULTED_LEGENDS, airports).map { it.iataCode })
    }

    @Test
    fun progressCountsOnlyVisitedMembers() {
        val airports = listOf(ap("LYR", lat = 78.2), ap("TOS", lat = 69.7))
        val polar = AirportWorldSets.progress(airports, setOf("id-LYR", "id-OTHER")).first { it.set == AirportWorldSet.POLAR_RUNWAYS }
        assertEquals(1, polar.done)
        assertEquals(2, polar.total)
    }
    @Test
    fun progressPreservesAllFourMembershipsAndSameCodeIdentities() {
        val active = ap("HKG", pax = 48_000_000L, lat = 23.0)
        val old = ap("HKG", pax = 50_000_000L, lat = 23.0, vaulted = true).copy(geoEntityId = "id-old-hkg")
        val closed = ap("OLD", pax = 60_000_000L, lat = 83.0, traits = listOf("SHORT_RUNWAY"), status = "CLOSED")
        val polarExtreme = ap("POL", lat = -66.5, traits = listOf("SPECIAL_APPROACH"))
        val inputs = listOf(old, closed, active, polarExtreme)
        val progress = AirportWorldSets.progress(inputs, setOf("id-old-hkg", "id-POL"))
        assertEquals(listOf(active), progress[0].members)
        assertEquals(emptyList(), progress[0].visited)
        assertEquals(listOf(polarExtreme), progress[1].visited)
        assertEquals(listOf(polarExtreme), progress[2].visited)
        assertEquals(listOf(old), progress[3].visited)
        for (result in progress) {
            assertEquals(AirportWorldSets.members(result.set, inputs), result.members)
        }
    }
}
