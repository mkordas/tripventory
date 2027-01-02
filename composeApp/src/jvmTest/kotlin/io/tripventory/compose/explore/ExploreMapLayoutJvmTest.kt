package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.PlaceArtStore
import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.WantEpisode
import kotlinx.datetime.LocalDate
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceSnapshotFetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.ImageInfo
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ExploreMapLayoutJvmTest {
    @Test
    fun `wide Explore pane fits measured viewport after route chrome`() {
        kotlin.test.assertEquals(702.dp, exploreWidePaneHeight(864.dp, 1000.dp, 162.dp, null))
        kotlin.test.assertEquals(502.dp, exploreWidePaneHeight(664.dp, 800.dp, 162.dp, null))
        kotlin.test.assertEquals(1680.dp, exploreWidePaneHeight(1800.dp, 1900.dp, 120.dp, null))
        kotlin.test.assertEquals(320.dp, exploreWidePaneHeight(664.dp, 800.dp, 550.dp, null))
        kotlin.test.assertEquals(250.dp, exploreWidePaneHeight(664.dp, 800.dp, 550.dp, 250.dp))
        kotlin.test.assertEquals(600.dp, exploreWidePaneHeight(null, 800.dp, 100.dp, 600.dp))
    }


    private class LayoutStorage : OfflineCacheStorage {
        private val data = linkedMapOf<String, String>()
        override fun getStringOrNull(key: String): String? = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }

    private class LayoutSettings : Settings {
        private val data = linkedMapOf<String, Any>()
        override val keys: Set<String> get() = data.keys
        override val size: Int get() = data.size
        override fun clear() = data.clear()
        override fun remove(key: String) { data.remove(key) }
        override fun hasKey(key: String): Boolean = key in data
        override fun putInt(key: String, value: Int) { data[key] = value }
        override fun getInt(key: String, defaultValue: Int): Int = data[key] as? Int ?: defaultValue
        override fun getIntOrNull(key: String): Int? = data[key] as? Int
        override fun putLong(key: String, value: Long) { data[key] = value }
        override fun getLong(key: String, defaultValue: Long): Long = data[key] as? Long ?: defaultValue
        override fun getLongOrNull(key: String): Long? = data[key] as? Long
        override fun putString(key: String, value: String) { data[key] = value }
        override fun getString(key: String, defaultValue: String): String = data[key] as? String ?: defaultValue
        override fun getStringOrNull(key: String): String? = data[key] as? String
        override fun putFloat(key: String, value: Float) { data[key] = value }
        override fun getFloat(key: String, defaultValue: Float): Float = data[key] as? Float ?: defaultValue
        override fun getFloatOrNull(key: String): Float? = data[key] as? Float
        override fun putDouble(key: String, value: Double) { data[key] = value }
        override fun getDouble(key: String, defaultValue: Double): Double = data[key] as? Double ?: defaultValue
        override fun getDoubleOrNull(key: String): Double? = data[key] as? Double
        override fun putBoolean(key: String, value: Boolean) { data[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = data[key] as? Boolean ?: defaultValue
        override fun getBooleanOrNull(key: String): Boolean? = data[key] as? Boolean
    }

    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `large Polish type renders repeat Want and conflict actions on a narrow phone`() {
        val placeId = "place"
        val state = ExploreState(
            footprintBeenIds = setOf(placeId),
            wantEpisodesByPlace = mapOf(placeId to listOf(WantEpisode("want", placeId, LocalDate(2026, 5, 1)))),
        )
        val model = placeActionModel(state, placeId, conflictIds = listOf("conflict"))
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        val width = 360
        val height = 844
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f, 2f),
            coroutineContext = Dispatchers.Unconfined) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides polish, LocalDensity provides Density(1f, 2f)) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(16.dp)) {
                            PlaceActions(model, placeId, "Machu Picchu", enabled = true, detailed = true,
                                onBeen = {}, onWant = {}, onLink = {}, onUnlink = {}, onDeleteHistory = {},
                                onRetryConflict = {}, onDiscardConflict = {})
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            val frame = scene.render(32_000_000L)
            try {
                Bitmap().use { bmp ->
                    assertTrue(bmp.allocPixels(ImageInfo.makeN32Premul(width, height)))
                    assertTrue(frame.readPixels(bmp))
                }
                System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
                    val bytes = frame.encodeToData(EncodedImageFormat.PNG)?.bytes
                    if (bytes != null) File(dir).apply { mkdirs() }.resolve("explore-polish-repeat-conflict-200.png").writeBytes(bytes)
                }
            } finally { frame.close() }
        } finally { scene.close() }
    }

    @Test
    fun `Explore illustrations resolve through both catalogue and UNESCO keys`() = runTest {
        val store = PlaceArtStore.default
        for ((key, ref) in listOf("sight-petra" to "0326", "sight-machu-picchu" to "0274", "sight-taj-mahal" to "0252")) {
            val drawing = kotlin.test.assertNotNull(resolveExploreArtwork(store, key)?.drawing)
            assertTrue(drawing.commandCount > 0)
            kotlin.test.assertEquals(drawing.layers, resolveExploreArtwork(store, "unesco-$ref")?.drawing?.layers)
        }

    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }

    private fun sampleSnapshot(dense: Boolean = false): PlaceSnapshotDto {
        val entries = listOf(
            PlaceSnapshotEntryDto(
                geoEntityId = "00000000-0000-0000-0000-000000000001",
                entityType = "ATTRACTION",
                name = "Machu Picchu",
                countryName = "Peru",
                countryIso3 = "PER",
                lifecycleStatus = "ACTIVE",
                latitude = -13.1631,
                longitude = -72.5450,
                categoryCode = "LANDMARK",
                rarityTier = "UNCOMMON",
                worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
                explore = ExploreMetadata(
                    prominence = 1,
                    artKey = "sight-machu-picchu",
                    unescoKind = "MIXED",
                    countryIso3s = listOf("PER"),
                    unescoRef = "274",
                ),
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "00000000-0000-0000-0000-000000000002",
                entityType = "ATTRACTION",
                name = "Tadż Mahal",
                countryName = "Indie",
                countryIso3 = "IND",
                lifecycleStatus = "ACTIVE",
                latitude = 27.1751,
                longitude = 78.0421,
                categoryCode = "LANDMARK",
                rarityTier = "UNCOMMON",
                worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
                explore = ExploreMetadata(
                    prominence = 2,
                    artKey = "unesco-0252",
                    unescoKind = "CULTURAL",
                    countryIso3s = listOf("IND"),
                    unescoRef = "252",
                ),
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "00000000-0000-0000-0000-000000000004",
                entityType = "ATTRACTION",
                name = "Petra",
                countryName = "Jordania",
                countryIso3 = "JOR",
                lifecycleStatus = "ACTIVE",
                latitude = 30.3285,
                longitude = 35.4444,
                categoryCode = "LANDMARK",
                rarityTier = "UNCOMMON",
                worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
                explore = ExploreMetadata(
                    prominence = 4,
                    artKey = "sight-petra",
                    unescoKind = "CULTURAL",
                    countryIso3s = listOf("JOR"),
                    unescoRef = "326",
                ),
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "00000000-0000-0000-0000-000000000003",
                entityType = "ATTRACTION",
                name = "Matterhorn",
                countryName = "Szwajcaria",
                countryIso3 = "CHE",
                lifecycleStatus = "ACTIVE",
                latitude = 45.9766,
                longitude = 7.6585,
                categoryCode = "PEAK",
                rarityTier = "UNCOMMON",
                worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_PEAKS_VOLCANOES"),
                explore = ExploreMetadata(
                    prominence = 3,
                    artKey = "sight-matterhorn",
                    countryIso3s = listOf("CHE", "ITA"),
                ),
            ),
            PlaceSnapshotEntryDto(
                geoEntityId = "00000000-0000-0000-0000-000000000005",
                entityType = "ATTRACTION",
                name = "Mont Blanc",
                countryName = "Francja",
                countryIso3 = "FRA",
                lifecycleStatus = "ACTIVE",
                latitude = 45.8326,
                longitude = 6.865,
                categoryCode = "PEAK",
                rarityTier = "UNCOMMON",
                worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_PEAKS_VOLCANOES"),
                explore = ExploreMetadata(
                    prominence = 5,
                    countryIso3s = listOf("FRA", "ITA"),
                ),
            ),
        )
        val places = if (!dense) entries else {
            val random = kotlin.random.Random(42)
            val centers = listOf(46.0 to 9.0, 37.0 to -99.0, -13.0 to -61.0, 34.0 to 105.0, -21.0 to 135.0, 4.0 to 24.0)
            data class Site(val name: String, val iso: String, val category: String, val lat: Double, val lon: Double)
            val sites = listOf(
                Site("Wieża Eiffla", "FRA", "LANDMARK", 48.858, 2.295),
                Site("Fuji", "JPN", "VOLCANO", 35.36, 138.73),
                Site("Wielki Kanion", "USA", "CANYON", 36.1, -112.1),
                Site("Iguazú", "ARG", "WATERFALL", -25.69, -54.44),
                Site("Zanzibar", "TZA", "ISLAND", -6.13, 39.32),
                Site("Kilimandżaro", "TZA", "PEAK", -3.07, 37.35),
                Site("Yellowstone", "USA", "PARK", 44.6, -110.5),
                Site("Uluru", "AUS", "LANDMARK", -25.34, 131.04),
                Site("Etna", "ITA", "VOLCANO", 37.75, 15.0),
                Site("Atakama", "CHL", "DESERT", -24.5, -69.25),
                Site("Góra Stołowa", "ZAF", "PEAK", -33.96, 18.4),
                Site("Jostedalsbreen", "NOR", "GLACIER", 61.71, 6.92),
                Site("Bali", "IDN", "ISLAND", -8.34, 115.1),
                Site("Crater Lake", "USA", "PARK", 42.91, -122.15),
                Site("Roraima", "VEN", "PEAK", 5.14, -60.76),
                Site("Wadi Rum", "JOR", "DESERT", 29.57, 35.42),
                Site("Santorini", "GRC", "ISLAND", 36.39, 25.46),
                Site("Aoraki", "NZL", "PEAK", -43.59, 170.14),
                Site("Seljalandsfoss", "ISL", "WATERFALL", 63.62, -19.99),
                Site("Jungfraujoch", "CHE", "LANDMARK", 46.55, 7.99),
                Site("Lanzarote", "ESP", "ISLAND", 29.05, -13.6),
                Site("Sinabung", "IDN", "VOLCANO", 3.17, 98.39),
                Site("Denali", "USA", "PEAK", 63.07, -151.01),
                Site("Zion", "USA", "PARK", 37.3, -113.0),
                Site("Komodo", "IDN", "ISLAND", -8.55, 119.45),
                Site("Perito Moreno", "ARG", "GLACIER", -50.5, -73.14),
                Site("Madera", "PRT", "ISLAND", 32.76, -16.96),
                Site("Ararat", "TUR", "PEAK", 39.7, 44.3),
                Site("Gobi", "MNG", "DESERT", 43.0, 105.0),
                Site("Cotopaxi", "ECU", "VOLCANO", -0.68, -78.44),
            )
            entries + List(300) { i ->
                val (lat, lon) = centers[i % centers.size]
                val site = sites.getOrNull(i) ?: Site(
                    "Test ${i + 1}", "FRA", sites[i % sites.size].category,
                    lat + random.nextDouble(-18.0, 18.0), lon + random.nextDouble(-24.0, 24.0),
                )
                PlaceSnapshotEntryDto(
                    geoEntityId = "00000000-0000-0000-0000-${(100 + i).toString().padStart(12, '0')}",
                    entityType = "ATTRACTION", lifecycleStatus = "ACTIVE", name = site.name,
                    latitude = site.lat, longitude = site.lon, categoryCode = site.category,
                    countryIso3 = site.iso, countryName = site.iso,
                    explore = ExploreMetadata(
                        prominence = 10 + i, countryIso3s = listOf(site.iso),
                        artKey = if (i == 0) "sight-eiffel-tower" else null,
                    ),
                )
            }
        }
        return PlaceSnapshotDto(
            version = "v-pl-layout",
            places = places,
            exploreEdition = ExploreEdition(
                activeAttractionCount = places.size,
                unescoKindsByRef = mapOf("274" to "MIXED", "252" to "CULTURAL", "326" to "CULTURAL"),
            ),
        )
    }

    private fun sampleRatings(snapshot: PlaceSnapshotDto): List<EditorialSightDto> {
        val rated = listOf("Petra" to 979, "Tadż Mahal" to 941, "Matterhorn" to 930, "Iguazú" to 950, "Fuji" to 912)
            .mapNotNull { (name, value) -> snapshot.places.firstOrNull { it.name == name }?.let { it to value } }
        return rated.mapIndexed { index, (place, value) ->
            val subject = "curated:sample-$index"
            EditorialSightDto(
                subjectId = subject,
                place = CandidatePreviewPlaceDto(subject, place.name, listOf(checkNotNull(place.countryIso3)), "LANDMARK",
                    checkNotNull(place.latitude), checkNotNull(place.longitude), canonicalIdentity = subject),
                canonicalEntityId = place.geoEntityId,
                publishedScore = PublishedSightScore(
                    SightScore(value, value, value, value, value, "Synthetic test data",
                        "https://example.invalid/synthetic-score", SightScoreStatus.REVIEWED),
                    index + 1, index + 1, rated.size, "2026-01-01",
                ),
                canRecordVisit = true,
            )
        }
    }

    @Test
    fun `polish phone explore map renders cleanly at 100 and 200 percent text scale`() = runTest(
        // Extra high-resolution previews are written only on request; the assertions need the default minute.
        timeout = (if (System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR").isNullOrBlank()) 60 else 300).seconds,
    ) {
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        val client = HttpClient(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) })
        val api = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl")
        val previewDir = System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR")
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

        try {
            suspend fun renderScenario(
                name: String, fontScale: Float, filteredMixed: Boolean, width: Int = 390, wanted: Boolean = false,
                allPins: Boolean = false, dense: Boolean = false,
                scale: Float = 1f, been: Boolean = false, height: Int = 844, arrange: (ExploreViewModel) -> Unit = {},
                taps: List<Offset> = emptyList(),
            ): ExploreViewModel {
                val store = PlaceLocalStore(LayoutStorage())
                val snapshot = sampleSnapshot(dense)
                store.save(snapshot)
                val sync = PlaceCatalogSync({ PlaceSnapshotFetch.NotModified }, store)
                val catalogue = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

                val readCache = OfflineReadCache(storage = LayoutStorage(), namespace = "local")
                val outbox = OfflineOutbox(settings = LayoutSettings(), namespace = "local")
                val vm = ExploreViewModel("local")
                val pane = when {
                    width >= 1064 -> IntSize(524, if (dense) 480 else 612)
                    width >= 864 -> IntSize(520, 718)
                    filteredMixed -> IntSize(width - 24, 152)
                    fontScale >= 1.5f -> IntSize(width - 24, 336)
                    else -> IntSize(width - 24, 194)
                }
                vm.camera.updateViewport(pane, 1f)
                vm.onViewportMeasured(pane.width.toFloat())
                vm.loadCatalogue(catalogue, "pl")
                vm.loadEditorialSights { sampleRatings(snapshot) }
                vm.updateExploreSnapshot(
                    ExploreStoreSnapshot(
                        accountNamespace = "local",
                        state = if (wanted) {
                            val id = snapshot.places.first().geoEntityId
                            ExploreState(wantEpisodesByPlace = mapOf(id to listOf(
                                WantEpisode("wanted", id, LocalDate(2026, 5, 1)),
                            )))
                        } else if (width >= 864 || dense) {
                            ExploreState(footprintBeenIds = buildSet {
                                add(snapshot.places.first().geoEntityId)
                                if (dense) {
                                    addAll(snapshot.places.filter { it.name in setOf("Wieża Eiffla", "Petra", "Tadż Mahal") }
                                        .map { it.geoEntityId })
                                    addAll(snapshot.places.drop(35).filterIndexed { i, _ -> i % 8 == 0 }.map { it.geoEntityId })
                                }
                                if (allPins) add(snapshot.places.first { it.name == "Matterhorn" }.geoEntityId)
                            })
                        } else if (been) ExploreState(footprintBeenIds = setOf(snapshot.places.last().geoEntityId))
                        else ExploreState.EMPTY,
                        serverRevision = "rev-1",
                        catalogueEdition = snapshot.version,
                        freshness = ExploreFreshness.FRESH,
                    )
                )
                vm.setShowAllPins(allPins)
                if (dense) assertTrue(vm.uiState.value.nodes.size in 5..299)
                if (filteredMixed) {
                    vm.applyUnescoBrowse(UnescoKind.MIXED)
                }

                arrange(vm)

                val pixelWidth = (width * scale).toInt()
                val pixelHeight = (height * scale).toInt()
                val scene = ImageComposeScene(
                    width = pixelWidth,
                    height = pixelHeight,
                    density = Density(scale, fontScale = fontScale),
                    coroutineContext = Dispatchers.Unconfined,
                ) {
                    TripventoryTheme {
                        CompositionLocalProvider(
                            LocalUiStrings provides polish,
                            LocalPlaceArtStore provides PlaceArtStore.default,
                            LocalDensity provides Density(scale, fontScale = fontScale),
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp)) {
                                    ExploreMapScreen(
                                        visitSaveScope = androidx.compose.runtime.rememberCoroutineScope(),
                                        viewModel = vm,
                                        api = api,
                                        placeCatalogue = catalogue,
                                        readCache = readCache,
                                        offlineOutbox = outbox,
                                        accountNamespace = "local",
                                        countryPrefsVersion = 0,
                                        active = true,
                                        onOpenEntity = {},
                                        onCheckIn = {},
                                        onQuickCapture = {},
                                        onOpenSettings = if (width < 840) ({}) else null,
                                    )
                                }
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    var time = 32_000_000L
                    for (tap in taps) {
                        scene.render(time).close()
                        val position = tap * scale
                        scene.sendPointerEvent(PointerEventType.Move, position)
                        scene.sendPointerEvent(PointerEventType.Press, position, button = PointerButton.Primary)
                        scene.sendPointerEvent(PointerEventType.Release, position, button = PointerButton.Primary)
                        repeat(40) { time += 32_000_000L; scene.render(time).close() }
                    }
                    if (scale > 1f || height != 844) repeat(40) { time += 32_000_000L; scene.render(time).close() }
                    val rendered = scene.render(time)
                    try {
                        Bitmap().use { bmp ->
                            assertTrue(bmp.allocPixels(ImageInfo.makeN32Premul(pixelWidth, pixelHeight)))
                            assertTrue(rendered.readPixels(bmp))
                            var nonBackground = 0
                            for (y in 0 until pixelHeight step 2) {
                                for (x in 0 until pixelWidth step 2) {
                                    if ((bmp.getColor(x, y) and 0xFFFFFF) != 0x101522) {
                                        nonBackground++
                                    }
                                }
                            }
                            assertTrue(nonBackground > 2000, "Expected rich rendered Explore map & sheet pixels for $name")
                        }
                        val tagged = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                            .associateBy { it.config.getOrNull(SemanticsProperties.TestTag) }
                        tagged["explore-pins-all"]?.let {
                            assertTrue(it.size.height >= 48 * scale && it.size.width >= 48 * scale, "Pill target ${it.size} in $name")
                        }
                        if (dense && height == 844 && scale == 1f) {
                            // Visited places sink below the fold here, so look at whichever rated rows are on screen.
                            val scores = tagged.filterKeys { it?.startsWith("explore-score-") == true }.values
                            assertTrue(scores.isNotEmpty() && scores.all {
                                it.config.getOrNull(SemanticsProperties.ContentDescription)?.single()?.startsWith("Tripventory Score 9,") == true
                            }, "Rated rows must show and announce their score")
                            val rows = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                                .filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("explore-result-") == true }
                            // The bottom navigation and safe insets are outside this isolated scene.
                            val complete = rows.count {
                                if (width < 864) it.boundsInRoot.width >= width * .8f && it.boundsInRoot.height >= 40f && it.boundsInRoot.bottom <= height - 88
                                else it.boundsInRoot.height >= 48f
                            }
                            assertTrue(complete >= (if (width < 864) 10 else 20), "Only $complete complete results")
                            assertTrue(vm.uiState.value.displayedIds.first() != snapshot.places.first().geoEntityId)
                            assertTrue(snapshot.places.first().geoEntityId in vm.uiState.value.displayedIds)
                            if (width >= 864) {
                                val shortcut = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                                    .single { it.config.getOrNull(SemanticsProperties.TestTag) == "explore-shortcut-PEAK" }
                                val point = shortcut.boundsInRoot.center
                                scene.sendPointerEvent(PointerEventType.Press, point, timeMillis = 100L, type = PointerType.Touch)
                                scene.sendPointerEvent(PointerEventType.Release, point, timeMillis = 160L, type = PointerType.Touch)
                                scene.render(180_000_000L).close()
                                kotlin.test.assertEquals(setOf("PEAK"), vm.uiState.value.query.filter.categories)
                                assertTrue(vm.uiState.value.displayedIds.isNotEmpty())
                                assertTrue(vm.uiState.value.displayedIds.all { catalogueId ->
                                    vm.uiState.value.catalogue?.index?.findById(catalogueId)?.categoryCode == "PEAK"
                                })
                            }
                        }
                        if (wanted && allPins) {
                            fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                            val tag = "explore-unesco-kind-${snapshot.places.first().geoEntityId}"
                            val badge = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                            val label = "UNESCO · ${polish.text(UnescoKind.MIXED.labelKey())}"
                            fun showsLabel() = nodes().any { node ->
                                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                            }
                            assertTrue(!showsLabel())
                            val center = badge.boundsInRoot.center
                            scene.sendPointerEvent(PointerEventType.Press, center, timeMillis = 100L, type = PointerType.Touch)
                            scene.sendPointerEvent(PointerEventType.Release, center, timeMillis = 160L, type = PointerType.Touch)
                            scene.render(180_000_000L).close()
                            scene.render(420_000_000L).use { popup ->
                                if (previewDir != null) popup.encodeToData(EncodedImageFormat.PNG)?.bytes?.let {
                                    File(previewDir, "explore-polish-map-unesco.png").writeBytes(it)
                                }
                            }
                            assertTrue(showsLabel(), "Tap must explain the UNESCO symbol")
                            kotlin.test.assertNull(vm.uiState.value.selectedPlaceId)
                        }
                        assertTrue(vm.uiState.value.stateKnown, "Expected Explore stateKnown for $name")
                        kotlin.test.assertEquals("rev-1", vm.uiState.value.stateSnapshot.serverRevision)
                        if (previewDir != null) {
                            val bytes = rendered.encodeToData(EncodedImageFormat.PNG)?.bytes
                            if (bytes != null) {
                                File(previewDir, "$name.png").writeBytes(bytes)
                            }
                        }
                    } finally {
                        rendered.close()
                    }
                } finally {
                    scene.close()
                }
                return vm
            }

            renderScenario("explore-polish-map-mobile", 1f, false, dense = true)
            renderScenario("explore-polish-map-mobile-all", 1f, false, dense = true, allPins = true)
            renderScenario("explore-polish-map-discover", 1f, false, width = 1120, dense = true)
            renderScenario("explore-polish-map-dense", 1f, false, width = 1120, allPins = true, dense = true)
            renderScenario("explore-polish-map-all", fontScale = 1f, filteredMixed = false, width = 1120, allPins = true)
            renderScenario("explore-polish-map-wide", fontScale = 1f, filteredMixed = false, width = 1120)
            renderScenario("explore-polish-map-phone-want", fontScale = 1f, filteredMixed = false, wanted = true, allPins = true)
            renderScenario("explore-polish-map-phone-100", fontScale = 1f, filteredMixed = false)
            renderScenario("explore-polish-map-phone-200", fontScale = 2f, filteredMixed = false)
            renderScenario("explore-polish-map-filtered-phone-100", fontScale = 1f, filteredMixed = true)
            renderScenario("explore-polish-map-want-narrow-200", fontScale = 2f, filteredMixed = false, width = 360, wanted = true)

            // Tapping a place overlays the map; the viewport the camera measures must stay the same.
            val select: (ExploreViewModel) -> Unit = { it.selectPlaceAndCenter(sampleSnapshot().places.last().geoEntityId) }
            for (fontScale in listOf(1f, 2f)) {
                val plain = renderScenario("explore-premium-plain-$fontScale", fontScale, filteredMixed = false, scale = 2f, been = true)
                val selected = renderScenario("explore-premium-selected-$fontScale", fontScale, filteredMixed = false,
                    scale = 2f, been = true, arrange = select)
                kotlin.test.assertEquals(plain.camera.viewportSize, selected.camera.viewportSize)
            }
            if (previewDir != null) {
                renderScenario("full-phone-640", 1f, false, width = 360, height = 640, scale = 2f, dense = true, allPins = true)
                renderScenario("full-phone-844", 1f, false, scale = 2f, dense = true, allPins = true)
                renderScenario("full-phone-844-peek", 1f, false, height = 845, scale = 2f, dense = true, allPins = true,
                    arrange = { it.setSheetStop(ExploreSheetStop.PEEK) })
                renderScenario("full-phone-844-selected", 1f, false, scale = 2f, been = true, allPins = true, arrange = select)
                for ((w, h) in listOf(960 to 768, 1340 to 900, 1820 to 1080, 2460 to 1340)) {
                    renderScenario("full-web-$w", 1f, false, width = w, height = h, allPins = true, dense = true)
                }
                val filters = Offset(System.getenv("EXPLORE_FILTER_X")?.toFloatOrNull() ?: 354f, 36f)
                renderScenario("explore-premium-filters", 1f, false, scale = 2f, taps = listOf(filters))
                renderScenario("explore-premium-info", 1f, false, scale = 2f, taps = listOf(Offset(348f, 98f)))
                val lens = Offset(System.getenv("EXPLORE_LENS_X")?.toFloatOrNull() ?: 246f, System.getenv("EXPLORE_LENS_Y")?.toFloatOrNull() ?: 36f)
                renderScenario("explore-premium-around", 1f, false, scale = 2f, been = true, taps = listOf(lens),
                    arrange = { it.camera.moveTo(io.tripventory.shared.explore.GeoPoint(45.9, 7.6), 8.0) })
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun `sunrise and sunset card renders at normal and large text`() {
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        for (fontScale in listOf(1f, 2f)) {
            val scene = ImageComposeScene(width = 780, height = 320, density = Density(2f, fontScale),
                coroutineContext = Dispatchers.Unconfined) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides polish, LocalDensity provides Density(2f, fontScale)) {
                        Surface(Modifier.fillMaxSize()) {
                            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp)) {
                                SolarStrip(io.tripventory.shared.explore.GeoPoint(52.23, 21.01))
                                SolarStrip(io.tripventory.shared.explore.GeoPoint(52.23, 21.01), height = 10_000.0, inFlight = true)
                            }
                        }
                    }
                }
            }
            try {
                repeat(20) { scene.render(it * 32_000_000L).close(); Thread.sleep(20) }
                val frame = scene.render(700_000_000L)
                val bytes = checkNotNull(frame.encodeToData(EncodedImageFormat.PNG)).bytes
                frame.close()
                assertTrue(bytes.size > 5_000, "The solar card must draw its icons and times")
                System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let {
                    File(it).apply { mkdirs() }.resolve("explore-solar-$fontScale.png").writeBytes(bytes)
                }
            } finally { scene.close() }
        }
    }
}
