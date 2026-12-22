package io.tripventory.geography

import io.tripventory.geography.application.AttractionSnapshotRow
import io.tripventory.geography.application.CitySnapshotRow
import io.tripventory.geography.application.PlaceSnapshotRepository
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.geography.application.SnapshotCountryParent
import io.tripventory.geography.application.VisitProfileCatalogLoader
import io.tripventory.sets.application.WorldSetCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** TV-819: the snapshot exports the reviewed automatic-visit mode, bundle version and profile atomically. */
class PlaceSnapshotAutoVisitTest {
    private val france = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000003"), "France", "FRA", "FR", "FRA")
    private val spain = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000006"), "Spain", "ESP", "ES", "ESP")
    private val qualified = UUID.fromString("a0000000-0000-4000-8000-000000000001")
    private val unsafe = UUID.fromString("a0000000-0000-4000-8000-000000000002")
    private val transboundary = UUID.fromString("a0000000-0000-4000-8000-000000000003")
    private val unprofiled = UUID.fromString("b0000000-0000-4000-8000-000000000004")

    private fun row(id: UUID, countries: List<SnapshotCountryParent> = listOf(france), lifecycle: String = "ACTIVE") = AttractionSnapshotRow(
        geoEntityId = id,
        name = "Fixture $id",
        lifecycleStatus = lifecycle,
        latitude = 48.859,
        longitude = 2.295,
        categoryCode = "LANDMARK",
        annualVisitors = null,
        visitorsSource = null,
        nearestHubKm = null,
        elevationMeters = null,
        isRoadlessIsland = false,
        unescoRef = null,
        withinCityBoundaryParentId = null,
        worldSetCodes = listOf("WORLD_ICONS_250"),
        parentCountries = countries
    )

    private fun service(rows: List<AttractionSnapshotRow>, loader: VisitProfileCatalogLoader) = PlaceSnapshotService(
        object : PlaceSnapshotRepository {
            override fun loadWorldSetAttractions() = rows
            override fun loadCuratedAndTopCities(
                curatedIso3: Set<String>,
                curatedLowerNames: Set<String>,
                curatedGeoNamesIds: Set<Long>,
                maxCities: Int
            ) =
                emptyList<CitySnapshotRow>()
        },
        WorldSetCatalogLoader(),
        cacheSeconds = 0,
        visitProfiles = loader,
        transactionManager = snapshotTestTransactionManager(),
    )

    @Test
    fun `PlaceSnapshot AutoVisit exports reviewed modes and ships geometry only when not OFF`() {
        val loader = VisitProfileCatalogLoader("autovisit-fixture/catalogue")
        val snapshot = service(
            listOf(row(qualified), row(unsafe), row(transboundary, listOf(france, spain)), row(unprofiled)),
            loader
        ).snapshot()
        val byId = snapshot.places.associateBy { it.geoEntityId }
        val version = loader.bundle.version
        assertEquals(version, snapshot.exploreEdition?.visitProfileVersion)
        snapshot.places.forEach { assertEquals(version, it.explore?.profileVersion) }

        val auto = byId.getValue(qualified).explore!!
        assertEquals("AUTO", auto.autoVisit)
        val reviewed = loader.bundle.profiles.getValue(qualified.toString())
        val detectorProfile = requireNotNull(auto.visitProfile)
        assertEquals(300, reviewed.dwellSeconds)
        assertEquals(25.0, reviewed.maxAccuracyM)
        assertEquals(3.0, reviewed.maxSpeedMps)
        assertEquals(reviewed.copy(dwellSeconds = 600, maxAccuracyM = 15.0, maxSpeedMps = 2.0), detectorProfile)
        assertEquals("SUGGEST", byId.getValue(transboundary).explore!!.autoVisit)
        for (id in listOf(unsafe, unprofiled)) {
            assertEquals("OFF", byId.getValue(id).explore!!.autoVisit)
            assertNull(byId.getValue(id).explore!!.visitProfile)
        }
    }

    @Test
    fun `PlaceSnapshot AutoVisit closed place is OFF and profile changes change the ETag`() {
        val fixture = VisitProfileCatalogLoader("autovisit-fixture/catalogue")
        val closed = service(listOf(row(qualified, lifecycle = "CLOSED")), fixture).snapshot()
        assertEquals("OFF", closed.places.single().explore!!.autoVisit)
        val withProfiles = service(listOf(row(qualified)), fixture).snapshot()
        val committed = service(listOf(row(qualified)), VisitProfileCatalogLoader()).snapshot()
        assertNotEquals(withProfiles.version, committed.version)
    }

    @Test
    fun `PlaceSnapshot AutoVisit committed bundle loads with a matching version and enables nothing unreviewed`() {
        val loader = VisitProfileCatalogLoader()
        assertTrue(loader.bundle.version.matches(Regex("[0-9a-f]{16}")))
        assertTrue(loader.bundle.classes.getValue("PEAK").maxMode.name == "SUGGEST")
        val snapshot = service(listOf(row(unprofiled)), loader).snapshot()
        assertEquals("OFF", snapshot.places.single().explore!!.autoVisit)
    }
}
