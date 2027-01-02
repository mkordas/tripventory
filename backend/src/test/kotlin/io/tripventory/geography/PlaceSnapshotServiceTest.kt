package io.tripventory.geography

import io.tripventory.geography.application.AttractionSnapshotRow
import io.tripventory.geography.application.CitySnapshotRow
import io.tripventory.geography.application.PlaceSnapshot
import io.tripventory.geography.application.PlaceSnapshotRepository
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.geography.application.SnapshotCountryParent
import io.tripventory.geography.application.VisitProfileCatalogLoader
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.RarityTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import javax.sql.DataSource

internal fun snapshotTestTransactionManager(connectionCount: AtomicInteger = AtomicInteger()): DataSourceTransactionManager {
    val dataSource = mock(DataSource::class.java)
    `when`(dataSource.connection).thenAnswer {
        connectionCount.incrementAndGet()
        mock(Connection::class.java)
    }
    return DataSourceTransactionManager(dataSource)
}

class PlaceSnapshotServiceTest {
    private val worldSets = WorldSetCatalogLoader()
    private val france = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000003"), "France", "FRA", "FR", "FRA")
    private val poland = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000001"), "Poland", "POL", "PL", "POL")
    private val brazil = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000004"), "Brazil", "BRA", "BR", "BRA")
    private val argentina = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000005"), "Argentina", "ARG", "AR", "ARG")
    private val unknownCountry = SnapshotCountryParent(UUID.fromString("10000000-0000-4000-8000-000000000099"), "Unknownland", "XXX", "XX", null)

    private class BlockingSnapshotRepository : PlaceSnapshotRepository {
        val attractionReads = AtomicInteger()
        val cityReads = AtomicInteger()
        val firstRead = CountDownLatch(1)
        val continueRead = CountDownLatch(1)

        override fun loadWorldSetAttractions(): List<AttractionSnapshotRow> {
            check(TransactionSynchronizationManager.isActualTransactionActive())
            check(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            if (attractionReads.incrementAndGet() == 1) {
                firstRead.countDown()
                check(continueRead.await(10, SECONDS)) { "test did not release the first catalogue read" }
            }
            return emptyList()
        }

        override fun loadCuratedAndTopCities(
            curatedIso3: Set<String>,
            curatedLowerNames: Set<String>,
            curatedGeoNamesIds: Set<Long>,
            maxCities: Int
        ): List<CitySnapshotRow> {
            check(TransactionSynchronizationManager.isActualTransactionActive())
            check(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            cityReads.incrementAndGet()
            return emptyList()
        }
    }

    @Test
    fun `public snapshot entry point has no enclosing Spring transaction advice`() {
        val serviceType = PlaceSnapshotService::class.java
        val snapshot = serviceType.getMethod("snapshot")
        assertNull(
            AnnotationTransactionAttributeSource().getTransactionAttribute(snapshot, serviceType),
            "Spring must not borrow a connection before a request reaches the snapshot cache or build gate",
        )
    }

    @Test
    fun `concurrent cache misses build the full place snapshot once`() {
        val repo = BlockingSnapshotRepository()
        val connections = AtomicInteger()
        val service = PlaceSnapshotService(
            repo, worldSets, cacheSeconds = 60, visitProfiles = VisitProfileCatalogLoader(),
            transactionManager = snapshotTestTransactionManager(connections),
        )
        val workers = Executors.newFixedThreadPool(2)
        val secondWorker = AtomicReference<Thread>()
        try {
            val first = workers.submit<PlaceSnapshot> { service.snapshot() }
            assertTrue(repo.firstRead.await(5, SECONDS))
            val second = workers.submit<PlaceSnapshot> {
                secondWorker.set(Thread.currentThread())
                service.snapshot()
            }
            // Do not release the blocked build until the second request is waiting at the gate,
            // or has already started a duplicate read (the behavior this test detects).
            val deadline = System.nanoTime() + SECONDS.toNanos(5)
            while (secondWorker.get()?.state != Thread.State.BLOCKED &&
                repo.attractionReads.get() == 1 && !second.isDone && System.nanoTime() < deadline) {
                LockSupport.parkNanos(100_000L)
            }
            assertEquals(Thread.State.BLOCKED, secondWorker.get()?.state, "second request should share the outstanding build")
            assertEquals(1, connections.get(), "the waiting request must not borrow a JDBC connection")
            repo.continueRead.countDown()
            val built = first.get(5, SECONDS)
            assertSame(built, second.get(5, SECONDS))
            assertSame(built, service.snapshot())
            assertEquals(1, connections.get(), "the follower and later cache hit must not borrow a JDBC connection")
            assertEquals(1, repo.attractionReads.get())
            assertEquals(1, repo.cityReads.get())
        } finally {
            repo.continueRead.countDown()
            workers.shutdownNow()
        }
    }

    @Test
    fun `invalidation during a build prevents it from repopulating the cache`() {
        val repo = BlockingSnapshotRepository()
        val service = PlaceSnapshotService(repo, worldSets, cacheSeconds = 60, visitProfiles = VisitProfileCatalogLoader(), transactionManager = snapshotTestTransactionManager())
        val workers = Executors.newFixedThreadPool(2)
        try {
            val original = workers.submit<PlaceSnapshot> { service.snapshot() }
            assertTrue(repo.firstRead.await(5, SECONDS))
            workers.submit { service.invalidate() }.get(5, SECONDS)
            repo.continueRead.countDown()
            val prior = original.get(5, SECONDS)
            val rebuilt = service.snapshot()
            assertEquals(prior.version, rebuilt.version)
            assertSame(rebuilt, service.snapshot())
            assertEquals(2, repo.attractionReads.get())
            assertEquals(2, repo.cityReads.get())
        } finally {
            repo.continueRead.countDown()
            workers.shutdownNow()
        }
    }

    private class FakeRepository(
        var attractions: List<AttractionSnapshotRow> = emptyList(),
        var cities: List<CitySnapshotRow> = emptyList()
    ) : PlaceSnapshotRepository {
        override fun loadWorldSetAttractions(): List<AttractionSnapshotRow> = attractions
        override fun loadCuratedAndTopCities(
            curatedIso3: Set<String>,
            curatedLowerNames: Set<String>,
            curatedGeoNamesIds: Set<Long>,
            maxCities: Int
        ): List<CitySnapshotRow> = cities
    }

    @Test
    fun `attractions expose rarity tier, WITHIN_CITY_BOUNDARY parent id, parent countries, and UNESCO set membership`() {
        val parisId = UUID.fromString("20000000-0000-4000-8000-000000000003")
        val eiffelId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val remotePeakId = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val transboundaryId = UUID.fromString("40000000-0000-4000-8000-000000000003")
        val unknownDataId = UUID.fromString("40000000-0000-4000-8000-000000000004")

        val repo = FakeRepository(
            attractions = listOf(
                AttractionSnapshotRow(
                    geoEntityId = eiffelId,
                    name = "Eiffel Tower",
                    lifecycleStatus = "ACTIVE",
                    latitude = 48.8584,
                    longitude = 2.2945,
                    categoryCode = "LANDMARK",
                    annualVisitors = 6_000_000,
                    visitorsSource = "SETE 2024",
                    nearestHubKm = 25.0,
                    elevationMeters = 33,
                    isRoadlessIsland = false,
                    unescoRef = null,
                    withinCityBoundaryParentId = parisId,
                    worldSetCodes = listOf("WORLD_ICONS_250"),
                    parentCountries = listOf(france)
                ),
                AttractionSnapshotRow(
                    geoEntityId = remotePeakId,
                    name = "Remote High Peak",
                    lifecycleStatus = "ACTIVE",
                    latitude = 10.0,
                    longitude = 10.0,
                    categoryCode = "PEAK",
                    annualVisitors = 4_000,
                    visitorsSource = "National Park Census 2024",
                    nearestHubKm = 450.0,
                    elevationMeters = 4_200,
                    isRoadlessIsland = false,
                    unescoRef = "999",
                    withinCityBoundaryParentId = null,
                    worldSetCodes = listOf("WORLD_PEAKS_VOLCANOES"),
                    parentCountries = listOf(france)
                ),
                AttractionSnapshotRow(
                    geoEntityId = transboundaryId,
                    name = "Iguazu Falls",
                    lifecycleStatus = "ACTIVE",
                    latitude = -25.6953,
                    longitude = -54.4367,
                    categoryCode = "WATERFALL",
                    annualVisitors = null,
                    visitorsSource = null,
                    nearestHubKm = 250.0,
                    elevationMeters = null,
                    isRoadlessIsland = false,
                    unescoRef = "303",
                    withinCityBoundaryParentId = null,
                    worldSetCodes = listOf("WORLD_WATERFALLS_CAVES_DESERTS"),
                    parentCountries = listOf(brazil, argentina)
                ),
                AttractionSnapshotRow(
                    geoEntityId = unknownDataId,
                    name = "Uncited Site",
                    lifecycleStatus = "ACTIVE",
                    latitude = 0.0,
                    longitude = 0.0,
                    categoryCode = "LANDMARK",
                    annualVisitors = 500, // uncited -> ignored per Tier E / RV-03
                    visitorsSource = null,
                    nearestHubKm = null,
                    elevationMeters = null,
                    isRoadlessIsland = false,
                    unescoRef = null,
                    withinCityBoundaryParentId = null,
                    worldSetCodes = listOf("WORLD_ICONS_250"),
                    parentCountries = listOf(unknownCountry)
                )
            )
        )

        val snapshot = PlaceSnapshotService(repo, worldSets, cacheSeconds = 0, visitProfiles = VisitProfileCatalogLoader(), transactionManager = snapshotTestTransactionManager()).snapshot()
        val byId = snapshot.places.associateBy { it.geoEntityId }

        val eiffel = byId.getValue(eiffelId)
        assertEquals(parisId, eiffel.withinCityBoundaryParentId)
        assertEquals(RarityTier.COMMON, eiffel.rarityTier)
        assertEquals(listOf(france.geoEntityId), eiffel.parentCountryIds)
        assertEquals(listOf("WORLD_ICONS_250"), eiffel.worldSetCodes)
        assertEquals(listOf("EU"), eiffel.explore?.continentCodes)

        val peak = byId.getValue(remotePeakId)
        assertEquals(RarityTier.MYTHIC, peak.rarityTier)
        assertEquals(listOf("UNESCO_SITES", "WORLD_PEAKS_VOLCANOES"), peak.worldSetCodes)

        val iguazu = byId.getValue(transboundaryId)
        assertEquals("Argentina, Brazil", iguazu.countryName)
        assertEquals(listOf("SA"), iguazu.explore?.continentCodes)
        assertNull(iguazu.countryIso3, "transboundary attraction must not pick a single ISO3")
        assertEquals(listOf(brazil.geoEntityId, argentina.geoEntityId).sorted(), iguazu.parentCountryIds)
        assertEquals(RarityTier.RARE, iguazu.rarityTier) // 250 km from hub -> index 2 -> RARE

        val uncited = byId.getValue(unknownDataId)
        assertNull(uncited.rarityTier, "uncited visitors without accessibility data must stay null (Tier E)")
    }

    @Test
    fun `cities enforce OD-11 visibility, match pinned city identities, deduplicate twins, and keep curated cities above cap`() {
        val parisGeo = UUID.fromString("20000000-0000-4000-8000-000000000010")
        val parisFixture = UUID.fromString("20000000-0000-4000-8000-000000000011")
        val krakowId = UUID.fromString("20000000-0000-4000-8000-000000000012")
        val lodzId = UUID.fromString("20000000-0000-4000-8000-000000000013")
        val smallTownId = UUID.fromString("20000000-0000-4000-8000-000000000014")

        val repo = FakeRepository(
            cities = listOf(
                CitySnapshotRow(parisGeo, "Paris", "Paris", "ACTIVE", 48.8566, 2.3522, 2_100_000, geoNamesIds = setOf(2988507L), listOf(france)),
                CitySnapshotRow(parisFixture, "Paris", "Paris", "ACTIVE", 48.8566, 2.3522, 2_100_000, geoNamesIds = emptySet(), listOf(france)),
                CitySnapshotRow(krakowId, "Kraków", "Kraków", "ACTIVE", 50.0647, 19.9445, 779_000, geoNamesIds = setOf(3094802L), listOf(poland)),
                CitySnapshotRow(lodzId, "Łódź", "Łódź", "ACTIVE", 51.7592, 19.4560, 670_000, geoNamesIds = setOf(1L), listOf(poland)),
                CitySnapshotRow(smallTownId, "Radom", "Radom", "ACTIVE", 51.4027, 21.1471, 200_000, geoNamesIds = setOf(1L), listOf(poland))
            )
        )

        // Cap at 3 cities: curated Paris + Kraków are always kept, plus top remaining city (Łódź), dropping Radom.
        val service = PlaceSnapshotService(repo, worldSets, cacheSeconds = 0, maxCities = 3, visitProfiles = VisitProfileCatalogLoader(), transactionManager = snapshotTestTransactionManager())
        val snapshot = service.snapshot()
        val byId = snapshot.places.associateBy { it.geoEntityId }

        assertEquals(3, snapshot.places.size)
        assertNull(byId[parisFixture], "non-GeoNames twin must be shadowed by GeoNames Paris")

        val paris = byId.getValue(parisGeo)
        assertEquals(listOf("NATIONAL_CAPITALS", "WORLD_TOP_CITIES_250"), paris.worldSetCodes)
        assertNotNull(paris.rarityTier)

        val krakow = byId.getValue(krakowId)
        assertEquals(listOf("WORLD_TOP_CITIES_250"), krakow.worldSetCodes)
        assertNotNull(krakow.rarityTier)

        val lodz = byId.getValue(lodzId)
        assertTrue(lodz.worldSetCodes.isEmpty(), "non-curated city must have empty worldSetCodes (OD-11)")
        assertNull(lodz.rarityTier, "non-curated city must never receive a rarityTier (OD-11)")
        assertNull(byId[smallTownId], "city beyond maxCities cap must be trimmed")

        // The serialized language map is deterministic and cannot alias a different collection of names.
        fun version(names: Map<String, String>) = PlaceSnapshotService.versionOf(listOf(lodz.copy(localizedNames = names)))
        assertNotEquals(version(mapOf("de" to "A, pl=B")), version(mapOf("de" to "A", "pl" to "B")))
        assertEquals(version(linkedMapOf("de" to "A", "pl" to "B")), version(linkedMapOf("pl" to "B", "de" to "A")))
        assertNotEquals(version(emptyMap()), version(mapOf("pl" to "Łódź testowa")))


        // Version changes when any snapshot field changes
        val versionBefore = snapshot.version
        repo.cities = repo.cities.map { if (it.geoEntityId == lodzId) it.copy(population = 680_000) else it }
        assertNotEquals(versionBefore, service.snapshot().version)
    }

    @Test
    fun `capital classification requires the pinned identity in the correct country`() {
        val pinned = UUID.randomUUID()
        val homonym = UUID.randomUUID()
        val wrongCountry = UUID.randomUUID()
        val repo = FakeRepository(
            cities = listOf(
                CitySnapshotRow(pinned, "Mazovian capital", "Warszawa", "ACTIVE", 52.23, 21.01, 1_700_000, setOf(756135L), listOf(poland)),
                CitySnapshotRow(homonym, "Warsaw", "Warsaw", "ACTIVE", 52.1, 21.1, 300, setOf(1L), listOf(poland)),
                CitySnapshotRow(wrongCountry, "Warsaw", "Warsaw", "ACTIVE", 48.8, 2.3, 300, setOf(756135L), listOf(france))
            )
        )
        val byId = PlaceSnapshotService(repo, worldSets, cacheSeconds = 0, maxCities = 3, visitProfiles = VisitProfileCatalogLoader(), transactionManager = snapshotTestTransactionManager())
            .snapshot().places.associateBy { it.geoEntityId }
        assertTrue("NATIONAL_CAPITALS" in byId.getValue(pinned).worldSetCodes)
        assertFalse("NATIONAL_CAPITALS" in byId.getValue(homonym).worldSetCodes)
        assertFalse("NATIONAL_CAPITALS" in byId.getValue(wrongCountry).worldSetCodes)
    }

    @Test
    fun `resolved top city classification uses the pinned identity in the correct country`() {
        val krakowId = requireNotNull(worldSets.catalog.topCities.single { it.iso3 == "POL" && it.name == "Krakow" }.geonameId)
        val pinned = UUID.randomUUID()
        val homonym = UUID.randomUUID()
        val wrongCountry = UUID.randomUUID()
        val repo = FakeRepository(
            cities = listOf(
                CitySnapshotRow(pinned, "Renamed canonical city", "Kraków", "ACTIVE", 50.06, 19.94, 779_000, setOf(krakowId), listOf(poland)),
                CitySnapshotRow(homonym, "Krakow", "Krakow", "ACTIVE", 50.06, 19.94, 300, setOf(1L), listOf(poland)),
                CitySnapshotRow(wrongCountry, "Kraków", "Kraków", "ACTIVE", 48.8, 2.3, 300, setOf(krakowId), listOf(france))
            )
        )
        val byId = PlaceSnapshotService(repo, worldSets, cacheSeconds = 0, maxCities = 3, visitProfiles = VisitProfileCatalogLoader(), transactionManager = snapshotTestTransactionManager())
            .snapshot().places.associateBy { it.geoEntityId }
        assertTrue("WORLD_TOP_CITIES_250" in byId.getValue(pinned).worldSetCodes)
        assertFalse("WORLD_TOP_CITIES_250" in byId.getValue(homonym).worldSetCodes)
        assertFalse("WORLD_TOP_CITIES_250" in byId.getValue(wrongCountry).worldSetCodes)
    }

}
