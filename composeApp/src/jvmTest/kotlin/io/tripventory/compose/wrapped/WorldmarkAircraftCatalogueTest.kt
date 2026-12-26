package io.tripventory.compose.wrapped

import io.tripventory.compose.FlightReferenceNames
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class WorldmarkAircraftCatalogueTest {
    @Test
    fun offlineChecklistMatchesTheFleetCatalogue() = runTest {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { it.resolve("backend/src/main/resources/catalogue/aircraft-types.tsv").isFile }
        val entries = root.resolve("backend/src/main/resources/catalogue/aircraft-types.tsv").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.drop(1).associate {
                val row = it.split('\t')
                row[0] to "${row[1]} ${row[3]}"
            }
        val catalogue = assertNotNull(FlightReferenceNames.aircraftCatalogue())
        assertEquals(entries, catalogue)
        val flights = listOf(" a320 ", "A320", "E195", "TEST", "", null).map {
            WrappedFlight(2020, 5, "KRK", "FRA", aircraftType = it)
        }
        val snapshot = WorldmarkSnapshot(WrappedInput(flights = flights, aircraftCatalogue = catalogue.keys), WorldmarkPlaces())
        val domain = AtlasRingDomain.AIRCRAFT
        val ring = snapshot.rings.single { it.domain == domain }
        assertEquals(2, ring.collected)
        assertEquals(entries.size, ring.total)
        assertEquals(setOf("TEST"), snapshot.unlistedTypes)
        assertEquals(setOf("A320", "E195"), snapshot.members(domain, emptyMap()).map { it.code }.toSet())
    }
}
