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
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ExploreMapLayoutJvmTest {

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

    private fun sampleSnapshot(): PlaceSnapshotDto {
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
        )
        return PlaceSnapshotDto(
            version = "v-pl-layout",
            places = entries,
            exploreEdition = ExploreEdition(
                activeAttractionCount = entries.size,
                unescoKindsByRef = mapOf("274" to "MIXED", "252" to "CULTURAL"),
            ),
        )
    }

    @Test
    fun `polish phone explore map renders cleanly at 100 and 200 percent text scale`() = runTest {
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        val store = PlaceLocalStore(LayoutStorage())
        val snapshot = sampleSnapshot()
        store.save(snapshot)
        val sync = PlaceCatalogSync({ PlaceSnapshotFetch.NotModified }, store)
        val catalogue = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)
        val client = HttpClient(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) })
        val api = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl")
        val readCache = OfflineReadCache(storage = LayoutStorage(), namespace = "pl-layout")
        val outbox = OfflineOutbox(settings = LayoutSettings(), namespace = "pl-layout")
        val previewDir = System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR")
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

        try {
            suspend fun renderScenario(
                name: String, fontScale: Float, filteredMixed: Boolean, width: Int = 390, wanted: Boolean = false,
                scale: Float = 1f, been: Boolean = false, arrange: (ExploreViewModel) -> Unit = {},
                taps: List<Offset> = emptyList(),
            ): ExploreViewModel {
                val vm = ExploreViewModel("pl-layout-$name")
                vm.camera.updateViewport(IntSize(width - 24, if (filteredMixed) 152 else 192), 1f)
                vm.onViewportMeasured((width - 24).toFloat())
                vm.loadCatalogue(catalogue, "pl")
                vm.updateExploreSnapshot(
                    ExploreStoreSnapshot(
                        accountNamespace = "pl-layout-$name",
                        state = if (wanted) {
                            val id = snapshot.places.first().geoEntityId
                            ExploreState(wantEpisodesByPlace = mapOf(id to listOf(
                                WantEpisode("wanted", id, LocalDate(2026, 5, 1)),
                            )))
                        } else if (been) ExploreState(footprintBeenIds = setOf(snapshot.places.last().geoEntityId))
                        else ExploreState.EMPTY,
                        serverRevision = "rev-1",
                        catalogueEdition = snapshot.version,
                        freshness = ExploreFreshness.FRESH,
                    )
                )
                if (filteredMixed) {
                    vm.applyUnescoBrowse(UnescoKind.MIXED)
                }

                arrange(vm)

                val height = 844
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
                                Box(Modifier.fillMaxSize().padding(12.dp)) {
                                    ExploreMapScreen(
                                        viewModel = vm,
                                        api = api,
                                        placeCatalogue = catalogue,
                                        readCache = readCache,
                                        offlineOutbox = outbox,
                                        accountNamespace = "pl-layout-$name",
                                        countryPrefsVersion = 0,
                                        active = true,
                                        onOpenEntity = {},
                                        onCheckIn = {},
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
                    if (scale > 1f) repeat(40) { time += 32_000_000L; scene.render(time).close() }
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

            renderScenario("explore-polish-map-phone-100", fontScale = 1f, filteredMixed = false)
            renderScenario("explore-polish-map-phone-200", fontScale = 2f, filteredMixed = false)
            renderScenario("explore-polish-map-filtered-phone-100", fontScale = 1f, filteredMixed = true)
            renderScenario("explore-polish-map-want-narrow-200", fontScale = 2f, filteredMixed = false, width = 360, wanted = true)

            // Tapping a place overlays the map; the viewport the camera measures must stay the same.
            val plain = renderScenario("explore-premium-plain", 1f, filteredMixed = false, scale = 2f, been = true)
            val select: (ExploreViewModel) -> Unit = { it.selectPlaceAndCenter(snapshot.places.last().geoEntityId) }
            for (fontScale in listOf(1f, 2f)) {
                val selected = renderScenario("explore-premium-selected-$fontScale", fontScale, filteredMixed = false,
                    scale = 2f, been = true, arrange = select)
                kotlin.test.assertEquals(plain.camera.viewportSize, selected.camera.viewportSize)
            }
            if (previewDir != null) {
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

    @Test
    fun `visited countries read as calm indigo land`() {
        val width = 390
        val scene = ImageComposeScene(width = width * 2, height = 1000, density = Density(2f),
            coroutineContext = Dispatchers.Unconfined) {
            TripventoryTheme {
                io.tripventory.compose.explore.map.AtlasBasemap(
                    camera = androidx.compose.runtime.remember {
                        io.tripventory.compose.explore.map.MapCameraState(
                            io.tripventory.shared.explore.GeoPoint(48.0, 12.0), 3.5)
                            .apply { updateViewport(IntSize(width * 2, 1000), 2f) }
                    },
                    visitedCountryKeys = setOf("PL", "IT", "CH", "AT", "POL", "ITA", "CHE", "AUT"),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        try {
            repeat(10) { scene.render(it * 32_000_000L).close(); Thread.sleep(20) }
            val frame = scene.render(700_000_000L)
            var indigo = 0
            Bitmap().use { bmp ->
                assertTrue(bmp.allocPixels(ImageInfo.makeN32Premul(width * 2, 1000)))
                assertTrue(frame.readPixels(bmp))
                for (y in 0 until 1000 step 4) for (x in 0 until width * 2 step 4) {
                    val pixel = bmp.getColor(x, y)
                    val red = pixel shr 16 and 0xFF
                    val green = pixel shr 8 and 0xFF
                    val blue = pixel and 0xFF
                    assertTrue(green <= blue, "Visited or plain land must not turn green at $x,$y")
                    if (blue > green + 40 && blue > 110 && red > 50) indigo++
                }
            }
            val bytes = frame.encodeToData(EncodedImageFormat.PNG)?.bytes
            frame.close()
            System.getenv("TRIPVENTORY_EXPLORE_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let {
                if (bytes != null) File(it).apply { mkdirs() }.resolve("explore-visited-land.png").writeBytes(bytes)
            }
            assertTrue(indigo > 200, "Visited countries must stand out, found $indigo samples")
        } finally { scene.close() }
    }
}
