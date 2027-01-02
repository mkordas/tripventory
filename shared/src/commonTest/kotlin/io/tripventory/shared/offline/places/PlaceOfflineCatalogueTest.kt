package io.tripventory.shared.offline.places

import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceOfflineCatalogueTest {
    @Test
    fun `on-demand copy loads once and invalidates a previously empty index`() = runTest {
        val store = PlaceLocalStore(FakeStorage())
        var calls = 0
        val sync = PlaceCatalogSync({
            calls++
            PlaceSnapshotFetch.Updated(sampleSnapshot())
        }, store)
        val catalogue = PlaceOfflineCatalogue(store, sync, Dispatchers.Unconfined)
        assertFalse(catalogue.isAvailable())

        assertTrue(catalogue.ensureAvailable() is PlaceRefreshResult.Updated)
        assertEquals("Paris", catalogue.findById("city-paris-fr")?.name)
        assertEquals(1, catalogue.snapshotUpdates.value)
        assertTrue(catalogue.ensureAvailable() is PlaceRefreshResult.Unchanged)
        assertEquals(1, calls, "A checked local copy must not send another network request")
        assertEquals(1, catalogue.snapshotUpdates.value)
    }

    @Test
    fun `bounded autocomplete matches the full ranking for broad prefixes and ties`() {
        val template = sampleSnapshot().places.first()
        val places = List(480) { index ->
            template.copy(
                geoEntityId = "id-${index.toString().padStart(3, '0')}",
                name = if (index % 2 == 0) "Saint George" else "Saint Georges",
                entityType = if (index % 5 == 0) "ATTRACTION" else "CITY",
                lifecycleStatus = if (index % 7 == 0) "RETIRED" else "ACTIVE",
                worldSetCodes = if (index % 3 == 0) listOf("WORLD_TOP_CITIES_250") else emptyList(),
                searchRank = (index % 4).toLong()
            )
        }.reversed()
        val index = PlaceSearchIndex(places)
        for (query in listOf("s", "saint", "saint geo", "saint fra")) {
            for (type in listOf(null, "CITY", "ATTRACTION")) {
                val full = index.search(query, entityType = type, limit = places.size)
                assertTrue(full.size > 64, "The fixture must exercise the bounded path: $query / $type")
                for (limit in listOf(1, 12, 64)) {
                    assertEquals(full.take(limit), index.search(query, type, limit), "$query / $type / $limit")
                }
            }
        }
    }

    private class FakeStorage : OfflineCacheStorage {
        val data = LinkedHashMap<String, String>()
        var capacityChars: Int? = null
        var failRemainingPuts = false

        fun usedChars(): Int = data.entries.sumOf { it.key.length + it.value.length }

        override fun getStringOrNull(key: String): String? = data[key]

        override fun putString(key: String, value: String) {
            if (failRemainingPuts) error("disk I/O failure")
            val cap = capacityChars
            if (cap != null) {
                val existing = data[key]?.let { key.length + it.length } ?: 0
                val next = usedChars() - existing + key.length + value.length
                if (next > cap) throw IllegalStateException("QuotaExceededError: storage limit reached")
            }
            data[key] = value
        }

        override fun remove(key: String) {
            data.remove(key)
        }
    }

    private fun sampleSnapshot(version: String = "v1"): PlaceSnapshotDto = PlaceSnapshotDto(
        version = version,
        places = listOf(
            PlaceSnapshotEntryDto(
                geoEntityId = "city-paris-fr",
                entityType = "CITY",
                name = "Paris",
                countryName = "France",
                countryIso3 = "FRA",
                latitude = 48.8566,
                longitude = 2.3522,
                rarityTier = "COMMON",
                parentCountryIds = listOf("country-fr"),
                worldSetCodes = listOf("NATIONAL_CAPITALS", "WORLD_TOP_CITIES_250"),
                searchRank = 2_100_000
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "city-paris-us",
                entityType = "CITY",
                name = "Paris",
                countryName = "United States",
                countryIso3 = "USA",
                latitude = 33.6609,
                longitude = -95.5555,
                rarityTier = null,
                parentCountryIds = listOf("country-us"),
                worldSetCodes = emptyList(),
                searchRank = 24_476
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "city-krakow",
                entityType = "CITY",
                name = "Kraków",
                countryName = "Poland",
                countryIso3 = "POL",
                latitude = 50.0647,
                longitude = 19.9445,
                rarityTier = "COMMON",
                parentCountryIds = listOf("country-pl"),
                worldSetCodes = listOf("WORLD_TOP_CITIES_250"),
                searchRank = 779_000
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "city-lodz",
                entityType = "CITY",
                name = "Łódź",
                countryName = "Poland",
                countryIso3 = "POL",
                latitude = 51.7592,
                longitude = 19.4560,
                rarityTier = null, // non-curated city: OD-11
                parentCountryIds = listOf("country-pl"),
                worldSetCodes = emptyList(),
                searchRank = 670_000
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "city-sao-paulo",
                entityType = "CITY",
                name = "São Paulo",
                countryName = "Brazil",
                countryIso3 = "BRA",
                latitude = -23.5505,
                longitude = -46.6333,
                rarityTier = "UNCOMMON",
                parentCountryIds = listOf("country-br"),
                worldSetCodes = listOf("WORLD_TOP_CITIES_250"),
                searchRank = 12_300_000
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "city-saint-denis",
                entityType = "CITY",
                name = "Saint-Denis",
                countryName = "Réunion",
                countryIso3 = "REU",
                latitude = -20.8789,
                longitude = 55.4481,
                rarityTier = null,
                parentCountryIds = listOf("country-re"),
                worldSetCodes = emptyList(),
                searchRank = 154_000
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "attr-eiffel",
                entityType = "ATTRACTION",
                name = "Eiffel Tower",
                countryName = "France",
                countryIso3 = "FRA",
                latitude = 48.8584,
                longitude = 2.2945,
                categoryCode = "LANDMARK",
                rarityTier = "COMMON",
                withinCityBoundaryParentId = "city-paris-fr",
                parentCountryIds = listOf("country-fr"),
                worldSetCodes = listOf("WORLD_ICONS_250")
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "attr-iguazu",
                entityType = "ATTRACTION",
                name = "Iguazu Falls",
                countryName = "Argentina, Brazil",
                countryIso3 = null,
                latitude = -25.6953,
                longitude = -54.4367,
                categoryCode = "WATERFALL",
                rarityTier = "UNCOMMON",
                withinCityBoundaryParentId = null,
                parentCountryIds = listOf("country-ar", "country-br"),
                worldSetCodes = listOf("UNESCO_SITES", "WORLD_WATERFALLS_CAVES_DESERTS")
            )
        )
    )

    @Test
    fun `codec round-trips full place snapshot including special characters and parent links`() {
        val original = PlaceSnapshotDto(
            version = "etag\t1\\v",
            places = sampleSnapshot().places + PlaceSnapshotEntryDto(
                geoEntityId = "attr-escaped",
                entityType = "ATTRACTION",
                name = "Line1\nLine2\tTab\\Slash\rCR",
                countryName = "Côte d'Ivoire",
                countryIso3 = "CIV",
                categoryCode = "PARK",
                rarityTier = "EPIC",
                withinCityBoundaryParentId = "city-abidjan",
                parentCountryIds = listOf("country-ci"),
                worldSetCodes = listOf("UNESCO_SITES")
            )
        )

        val encoded = PlaceSnapshotCodec.encode(original)
        assertEquals(original, PlaceSnapshotCodec.decode(encoded))
    }

    @Test
    fun `localized names survive the local copy`() {
        val named = sampleSnapshot("v1").let { it.copy(places = it.places.map { p -> p.copy(localizedNames = mapOf("pl" to "Rzym")) }) }
        assertEquals(named, PlaceSnapshotCodec.decode(PlaceSnapshotCodec.encode(named)))
    }

    @Test
    fun `copy from before localized names stays readable offline and is downloaded again`() = runTest {
        val storage = FakeStorage()
        val store = PlaceLocalStore(storage)
        val old = sampleSnapshot("v1")
        val rows = PlaceSnapshotCodec.encode(old).trimEnd().split('\n').drop(1).map { it.substringBeforeLast('\t') }
        ChunkedLocalStore(storage, "tripventory.places.v1")
            .write((listOf("TVPL2\tv1\t${rows.size}") + rows).joinToString("\n"), "v1|${rows.size}")
        assertEquals(old, store.load())

        val named = old.copy(places = old.places.map { it.copy(localizedNames = mapOf("pl" to "Rzym")) })
        var advertised: String? = "unset"
        PlaceCatalogSync({ known -> advertised = known; PlaceSnapshotFetch.Updated(named) }, store).refresh()

        assertNull(advertised)
        assertEquals(named, store.load())
    }

    @Test
    fun `codec rejects malformed headers, forbidden entity types, bad escapes, and count mismatches`() {
        assertNull(PlaceSnapshotCodec.decode(""))
        assertNull(PlaceSnapshotCodec.decode("BADMAGIC\tv1\t0\n"))
        assertNull(PlaceSnapshotCodec.decode("TVPL1\tv1\t2\n"))
        val valid = PlaceSnapshotCodec.encode(sampleSnapshot("v1"))
        // Corrupt entity type to forbidden ADMIN_REGION (FP-04)
        assertNull(PlaceSnapshotCodec.decode(valid.replace("\tCITY\t", "\tADMIN_REGION\t")))
        // Corrupt escape sequence
        assertNull(PlaceSnapshotCodec.decode(valid.replace("Eiffel Tower", "Eiffel\\xTower")))
        // Truncate last line
        assertNull(PlaceSnapshotCodec.decode(valid.lines().dropLast(2).joinToString("\n")))
    }

    @Test
    fun `local store chunks an 8400-place snapshot cleanly into ChunkedLocalStore and reloads it`() {
        val storage = FakeStorage()
        val store = PlaceLocalStore(storage, maxChunkChars = 100_000)
        val largePlaces = (0 until 8_400).map { i ->
            val isAttraction = i < 400
            PlaceSnapshotEntryDto(
                geoEntityId = "00000000-0000-4000-8000-${i.toString().padStart(12, '0')}",
                entityType = if (isAttraction) "ATTRACTION" else "CITY",
                name = if (isAttraction) "Wonder $i" else "City $i",
                countryName = "Country ${i % 195}",
                countryIso3 = "C${(i % 90 + 10)}",
                latitude = (i % 180) - 90.0,
                longitude = (i % 360) - 180.0,
                categoryCode = if (isAttraction) "LANDMARK" else null,
                rarityTier = if (isAttraction) "RARE" else null,
                withinCityBoundaryParentId = if (isAttraction) "00000000-0000-4000-8000-000000000500" else null,
                parentCountryIds = listOf("10000000-0000-4000-8000-${(i % 195).toString().padStart(12, '0')}"),
                worldSetCodes = if (isAttraction) listOf("WORLD_ICONS_250") else emptyList(),
                searchRank = if (isAttraction) null else (1_000_000L - i)
            )
        }
        val snapshot = PlaceSnapshotDto("v8400", largePlaces)

        assertEquals(LocalWriteResult.Stored, store.save(snapshot))
        val chunkKeys = storage.data.keys.filter { ".c" in it }
        assertTrue(chunkKeys.size >= 8, "Expected chunked storage across multiple keys, got ${chunkKeys.size}")
        val reloaded = store.load()
        assertNotNull(reloaded)
        assertEquals("v8400", reloaded.version)
        assertEquals(8_400, reloaded.places.size)
        assertEquals(snapshot.places.first(), reloaded.places.first())
        assertEquals(snapshot.places.last(), reloaded.places.last())
    }

    @Test
    fun `local store surfaces QuotaExceeded and keeps previous copy readable`() {
        val storage = FakeStorage()
        val store = PlaceLocalStore(storage, maxChunkChars = 1_000)
        val first = sampleSnapshot("v1")
        assertEquals(LocalWriteResult.Stored, store.save(first))

        storage.capacityChars = storage.usedChars() + 50
        val huge = PlaceSnapshotDto("v2", List(200) { i -> first.places[0].copy(geoEntityId = "city-$i", name = "Very Long City Name $i") })
        assertEquals(LocalWriteResult.QuotaExceeded, store.save(huge))
        assertEquals(first, store.load())
    }

    @Test
    fun `sync uses ETag If-None-Match, self-heals corrupt copies, and refuses empty replacement`() = runTest {
        val storage = FakeStorage()
        val store = PlaceLocalStore(storage)
        val seenVersions = mutableListOf<String?>()
        var nextFetch: PlaceSnapshotFetch = PlaceSnapshotFetch.Updated(sampleSnapshot("v1"))
        val sync = PlaceCatalogSync({ known ->
            seenVersions += known
            nextFetch
        }, store)

        assertEquals(PlaceRefreshResult.Updated("v1", 8), sync.refresh())
        assertEquals(listOf<String?>(null), seenVersions)

        nextFetch = PlaceSnapshotFetch.NotModified
        assertEquals(PlaceRefreshResult.Unchanged("v1"), sync.refresh())
        assertEquals(listOf<String?>(null, "v1"), seenVersions)

        // Empty server payload must never wipe a verified local copy
        nextFetch = PlaceSnapshotFetch.Updated(PlaceSnapshotDto("v-empty", emptyList()))
        assertTrue(sync.refresh() is PlaceRefreshResult.Failed)
        assertEquals("v1", store.load()?.version)

        // Corrupt a chunk -> next refresh advertises knownVersion=null and repairs
        val chunkKey = storage.data.keys.first { ".c" in it }
        storage.data[chunkKey] = "corrupted"
        nextFetch = PlaceSnapshotFetch.Updated(sampleSnapshot("v2"))
        assertEquals(PlaceRefreshResult.Updated("v2", 8), sync.refresh())
        assertEquals(null, seenVersions.last())
        assertEquals("v2", store.load()?.version)
    }

    @Test
    fun `incomplete map edition never replaces a verified local copy`() = runTest {
        val store = PlaceLocalStore(FakeStorage())
        val site = PlaceSnapshotEntryDto("site", "ATTRACTION", "Site", worldSetCodes = listOf("WORLD_UNESCO"),
            explore = ExploreMetadata(1, unescoKind = "NATURAL", unescoRef = "1"))
        val complete = PlaceSnapshotDto("v1", listOf(site), ExploreEdition(1, mapOf("1" to "NATURAL")))
        var next = complete
        val sync = PlaceCatalogSync({ PlaceSnapshotFetch.Updated(next) }, store)
        assertEquals(PlaceRefreshResult.Updated("v1", 1), sync.refresh())
        next = complete.copy(version = "wrong", places = listOf(site.copy(explore = site.explore!!.copy(unescoKind = "MIXED"))))
        assertTrue(sync.refresh() is PlaceRefreshResult.Failed)
        assertEquals(complete, store.load())
        next = complete.copy(version = "legacy", exploreEdition = null)
        assertTrue(sync.refresh() is PlaceRefreshResult.Failed)
        assertEquals(complete, store.load())
        next = complete.copy(version = "v2")
        assertEquals(PlaceRefreshResult.Updated("v2", 1), sync.refresh())
    }

    @Test
    fun `prefix search is diacritic-insensitive, supports city+country disambiguation, and enforces OD-11 city visibility`() = runTest {
        val storage = FakeStorage()
        val store = PlaceLocalStore(storage)
        var current = sampleSnapshot("v1")
        val sync = PlaceCatalogSync({ PlaceSnapshotFetch.Updated(current) }, store)
        val catalogue = PlaceOfflineCatalogue(store, sync, Dispatchers.Unconfined)

        assertFalse(catalogue.isAvailable())
        assertEquals(PlaceRefreshResult.Updated("v1", 8), catalogue.refresh())
        assertTrue(catalogue.isAvailable())

        // Diacritics folded: krakow -> Kraków, lodz -> Łódź, sao pa -> São Paulo, decomposed accent -> Kraków
        assertEquals("city-krakow", catalogue.searchCities("krakow").first().geoEntityId)
        assertEquals("city-krakow", catalogue.searchCities("Krako\u0301w").first().geoEntityId)
        assertEquals("city-lodz", catalogue.searchCities("lodz").first().geoEntityId)
        assertEquals("city-sao-paulo", catalogue.searchCities("sao pa").first().geoEntityId)
        assertEquals("city-saint-denis", catalogue.searchCities("saint d").first().geoEntityId)

        // Word-start prefix inside multi-word attraction name
        assertEquals("attr-eiffel", catalogue.search("tower").first().geoEntityId)
        assertEquals("city-paris-fr", catalogue.findById("attr-eiffel")?.withinCityBoundaryParentId)
        assertEquals(listOf("country-ar", "country-br"), catalogue.findById("attr-iguazu")?.parentCountryIds)

        // Homonym ranking: Paris, France (capital + higher searchRank) beats Paris, US
        val parisResults = catalogue.searchCities("paris")
        assertEquals(listOf("city-paris-fr", "city-paris-us"), parisResults.map { it.geoEntityId })
        // Country-qualified prefix disambiguates to Paris, United States
        assertEquals(listOf("city-paris-us"), catalogue.searchCities("paris uni").map { it.geoEntityId })
        assertEquals(listOf("city-paris-us"), catalogue.searchCities("paris usa").map { it.geoEntityId })

        // searchCities never returns ATTRACTION entities
        assertTrue(catalogue.searchCities("eiffel").isEmpty())

        // OD-11: non-curated cities (Łódź, Paris US, Saint-Denis) are searchable for picking, never in worldSetEntities
        val worldSetIds = catalogue.worldSetEntities().map { it.geoEntityId }.toSet()
        assertTrue("city-paris-fr" in worldSetIds)
        assertTrue("city-krakow" in worldSetIds)
        assertTrue("attr-eiffel" in worldSetIds)
        assertFalse("city-lodz" in worldSetIds)
        assertFalse("city-paris-us" in worldSetIds)
        assertFalse("city-saint-denis" in worldSetIds)
        assertNull(catalogue.findById("city-lodz")?.rarityTier)
        assertFalse(catalogue.findById("city-lodz")!!.isCuratedCity)
        assertTrue(catalogue.findById("city-paris-fr")!!.isCuratedCity)

        // Refresh with updated snapshot invalidates the in-memory index
        current = PlaceSnapshotDto(
            version = "v2",
            places = current.places + PlaceSnapshotEntryDto(
                geoEntityId = "city-zurich",
                entityType = "CITY",
                name = "Zürich",
                countryName = "Switzerland",
                countryIso3 = "CHE",
                worldSetCodes = listOf("WORLD_TOP_CITIES_250"),
                rarityTier = "COMMON",
                searchRank = 421_000
            )
        )
        assertEquals(PlaceRefreshResult.Updated("v2", 9), catalogue.refresh())
        assertEquals("city-zurich", catalogue.searchCities("zurich").first().geoEntityId)
    }
}

class PlaceTranslatedNameSearchTest {
    @Test
    fun `translated name finds a city and is shown in that language`() {
        val rome = PlaceSnapshotEntryDto("rome", "CITY", "Rome", localizedNames = mapOf("pl" to "Rzym"))
        val found = PlaceSearchIndex(listOf(rome)).search("Rzym").single()
        assertEquals("Rzym", found.toPlaceDto("pl").name)
        assertEquals("Rome", found.toPlaceDto("en").name)
        assertEquals("rome", PlaceSearchIndex(listOf(rome)).search("rom").single().geoEntityId)
    }
}
