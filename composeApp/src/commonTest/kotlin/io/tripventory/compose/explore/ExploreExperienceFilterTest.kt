package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntSize
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceSnapshotFetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class ExperienceFilterTestStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class ExploreExperienceFilterTest {
    private fun mask(vararg months: Int): Int = months.fold(0) { acc, m -> acc or (1 shl (m - 1)) }

    private fun entry(
        id: String,
        name: String,
        lat: Double,
        lon: Double,
        prominence: Int,
        experience: ExperienceSummaryDto?,
        countryIso3: String? = null,
        unescoRef: String? = null,
    ) = PlaceSnapshotEntryDto(
        geoEntityId = id,
        entityType = "ATTRACTION",
        name = name,
        countryIso3 = countryIso3,
        worldSetCodes = if (unescoRef != null) listOf("WORLD_UNESCO") else emptyList(),
        latitude = lat,
        longitude = lon,
        lifecycleStatus = "ACTIVE",
        explore = ExploreMetadata(
            prominence = prominence,
            countryIso3s = listOfNotNull(countryIso3),
            unescoRef = unescoRef,
            unescoKind = if (unescoRef != null) "CULTURAL" else null,
            experience = experience,
        ),
    )

    private suspend fun loadedVm(): ExploreViewModel {
        val places = listOf(
            entry(
                id = "d565727b-7fc1-3f0d-922b-69663d4af362",
                name = "Dholavira: a Harappan City",
                countryIso3 = "IND",
                unescoRef = "1645",
                lat = 23.8884,
                lon = 70.2133,
                prominence = 1,
                experience = ExperienceSummaryDto(
                    bestMonthsMask = mask(11, 12, 1, 2),
                    detourWorthiness = DetourWorthiness.WORTH_A_STOP,
                    highCrowdRisk = false,
                    stepFreeAccessible = false,
                ),
            ),
            entry(
                id = "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c",
                name = "Colosseum",
                countryIso3 = "ITA",
                lat = 41.8902,
                lon = 12.4922,
                prominence = 2,
                experience = ExperienceSummaryDto(
                    bestMonthsMask = mask(4, 5, 10),
                    detourWorthiness = DetourWorthiness.WORLD_JOURNEY,
                    highCrowdRisk = true,
                    stepFreeAccessible = true,
                ),
            ),
            entry(
                id = "e2a21283-f9b7-26e7-864c-b426d39a2a7e",
                name = "Eiffel Tower",
                countryIso3 = "FRA",
                lat = 48.8584,
                lon = 2.2945,
                prominence = 3,
                experience = ExperienceSummaryDto(
                    bestMonthsMask = mask(4, 5, 6, 9, 10),
                    detourWorthiness = DetourWorthiness.MAJOR_DETOUR,
                    highCrowdRisk = true,
                    stepFreeAccessible = true,
                ),
            ),
            entry(
                id = "00000000-0000-0000-0000-000000000099",
                name = "Unknown Place",
                lat = 10.0,
                lon = 10.0,
                prominence = 4,
                experience = null,
            ),
        )
        val snapshot = PlaceSnapshotDto(
            version = "v-exp-1",
            places = places,
            exploreEdition = ExploreEdition(activeAttractionCount = places.size, unescoKindsByRef = mapOf("1645" to "CULTURAL")),
        )
        val store = PlaceLocalStore(ExperienceFilterTestStorage())
        val sync = PlaceCatalogSync({ PlaceSnapshotFetch.Updated(snapshot) }, store)
        val catalogue = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)
        val vm = ExploreViewModel("test-user")
        vm.camera.updateViewport(IntSize(900, 600))
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(catalogue, "en")
        vm.setMapHidden(true) // global scope so all loaded attractions are visible regardless of camera
        assertEquals(4, vm.uiState.value.displayedIds.size, "Fixture must load a complete catalogue before applying filters")
        return vm
    }

    @Test
    fun `selecting month 1 surfaces wrap-around 11-2 attractions and excludes unknown`() = runTest {
        val vm = loadedVm()
        vm.setBestInMonth(1)
        assertTrue(vm.uiState.value.hasActiveFilters)
        assertEquals(listOf("d565727b-7fc1-3f0d-922b-69663d4af362"), vm.uiState.value.displayedIds)

        vm.setBestInMonth(3)
        assertTrue(vm.uiState.value.displayedIds.isEmpty())
    }

    @Test
    fun `step-free excludes unknown and non-step-free attractions`() = runTest {
        val vm = loadedVm()
        vm.toggleStepFreeOnly()
        assertTrue(vm.uiState.value.hasActiveFilters)
        assertEquals(
            setOf("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c", "e2a21283-f9b7-26e7-864c-b426d39a2a7e"),
            vm.uiState.value.displayedIds.toSet(),
        )
    }

    @Test
    fun `detour and avoid peak crowds compose and clearFilters resets all experience predicates`() = runTest {
        val vm = loadedVm()
        vm.toggleTopDetourWorthiness()
        assertTrue(vm.uiState.value.hasActiveFilters)
        assertEquals(
            setOf("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c", "e2a21283-f9b7-26e7-864c-b426d39a2a7e"),
            vm.uiState.value.displayedIds.toSet(),
        )

        vm.toggleExcludeHighCrowdRisk()
        assertTrue(vm.uiState.value.hasActiveFilters)
        assertTrue(vm.uiState.value.displayedIds.isEmpty())

        vm.clearFilters()
        assertFalse(vm.uiState.value.hasActiveFilters)
        assertEquals(4, vm.uiState.value.displayedIds.size)
    }
}
