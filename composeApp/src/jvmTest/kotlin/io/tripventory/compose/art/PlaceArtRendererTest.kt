package io.tripventory.compose.art

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.compose.motion.CollectorArtwork
import io.tripventory.compose.motion.CollectorMark
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import io.tripventory.shared.art.PlaceArtSvgSubset
import io.tripventory.shared.domain.RarityTier
import java.io.File
import java.security.MessageDigest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PlaceArtRendererTest {
    private val fixtureKeys = listOf("sight-eiffel-tower", "sight-matterhorn", "unesco-0252")

    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    private fun fixtureStore(): PlaceArtStore {
        val dir = locateFixturesDir()
        val drawings = fixtureKeys.map { key ->
            val file = File(dir, "$key.svg")
            assertTrue(file.isFile, "Missing fixture SVG: ${file.absolutePath}")
            PlaceArtSvgSubset.parse(key, file.readText(Charsets.UTF_8))
        }
        val pack = PlaceArtPack.write(drawings)
        return PlaceArtStore(InMemoryPlaceArtByteSource(pack))
    }

    @Test
    fun collectionPictogramsDifferentiateCuratedLandmarksAndParkLandscapes() {
        val landmarks = listOf("sight-pyramids-giza", "sight-colosseum", "sight-angkor-wat", "sight-sagrada-familia",
            "sight-big-ben", "sight-tower-of-london", "sight-notre-dame-paris", "sight-ha-long-bay")
        assertEquals(landmarks.size, landmarks.map { assertNotNull(CollectibleEmblems.collectionPictogram(it)).name }.toSet().size)
        val parks = listOf("sight-amboseli", "sight-arches", "sight-banff", "sight-tatra", "sight-vatnajokull",
            "sight-torres-del-paine", "sight-serengeti")
        assertEquals(parks.size, parks.map { assertNotNull(CollectibleEmblems.collectionPictogram(it)).name }.toSet().size)
        assertEquals(null, CollectibleEmblems.collectionPictogram("sight-unknown"))
        assertNotEquals(CollectibleEmblems.Landmark, CollectibleEmblems.WorldIcons)
        assertNotEquals(CollectibleEmblems.Industrial, CollectibleEmblems.Waterfall)
    }

    @Test
    fun bundledPackMatchesCompiledFixtureDrawings() {
        val artDir = locateBundledArtDir()
        val indexFile = File(artDir, PlaceArtPackIndex.INDEX_FILE_NAME)
        assertTrue(indexFile.isFile, "Expected compiled pack index at ${indexFile.absolutePath}")
        val index = PlaceArtPackIndex.decode(indexFile.readBytes())
        assertEquals(fixtureKeys, index.artKeys())
        val compiled = PlaceArtPack.write(fixtureKeys.map { key ->
            PlaceArtSvgSubset.parse(key, File(locateFixturesDir(), "$key.svg").readText(Charsets.UTF_8))
        })
        assertTrue(compiled.indexBytes.contentEquals(indexFile.readBytes()), "Bundled index must match source SVGs")
        for (chunk in compiled.chunks) {
            assertTrue(chunk.bytes.contentEquals(File(artDir, chunk.fileName).readBytes()),
                "Bundled art chunk must match source SVGs: ${chunk.fileName}")
        }
        for (i in 0 until index.chunkCount) {
            val chunkFile = File(artDir, PlaceArtPackIndex.chunkFileName(i))
            assertTrue(chunkFile.isFile, "Missing chunk ${chunkFile.absolutePath}")
            assertTrue(chunkFile.length() < PlaceArtPack.MAX_ALLOWED_CHUNK_BYTES, "Chunk exceeds 512 KB cap")
        }
        val store = PlaceArtStore.default
        for (key in fixtureKeys) {
            assertNotNull(store.getSyncOrNull(key), "Default bundled store should resolve '$key'")
        }
        assertEquals("unesco-0252", store.getSyncOrNull("sight-taj-mahal")?.artKey,
            "The canonical catalogue key must also resolve the bundled Taj Mahal pilot")
    }

    @Test
    fun goldenRendersAcrossThreeLodsFourStatesAndLightDarkAreDeterministicAndDistinct() {
        val store = fixtureStore()
        val lodSizes = listOf(ArtLod.GLYPH to 24, ArtLod.ICON to 48, ArtLod.PLATE to 128)

        for (key in fixtureKeys) {
            val hashes = LinkedHashMap<String, String>()
            for ((lod, px) in lodSizes) {
                for (state in InkState.entries) {
                    for (dark in listOf(false, true)) {
                        val first = PlaceArtRasterizer.bitmap(
                            artKey = key,
                            state = state,
                            sizePx = px,
                            darkTheme = dark,
                            lod = lod,
                            store = store
                        )
                        val second = PlaceArtRasterizer.bitmap(
                            artKey = key,
                            state = state,
                            sizePx = px,
                            darkTheme = dark,
                            lod = lod,
                            store = store
                        )
                        val h1 = sha256(first)
                        val h2 = sha256(second)
                        assertEquals(h1, h2, "Non-deterministic render for $key $lod $state dark=$dark")
                        assertTrue(nonTransparentPixelCount(first) > 0, "Empty render for $key $lod $state dark=$dark")
                        hashes["$lod/$state/$dark"] = h1
                    }
                }
                // All 4 states at a given LOD + theme must be visually distinct.
                val lightStates = InkState.entries.map { hashes["$lod/$it/false"] }.toSet()
                val darkStates = InkState.entries.map { hashes["$lod/$it/true"] }.toSet()
                assertEquals(4, lightStates.size, "Expected 4 distinct light states for $key at $lod")
                assertEquals(4, darkStates.size, "Expected 4 distinct dark states for $key at $lod")
                // Light and dark themes must differ for inked renders.
                assertNotEquals(hashes["$lod/INKED/false"], hashes["$lod/INKED/true"], "Light/dark should differ for $key $lod")
            }
        }
    }

    @Test
    fun composablePlaceArtMatchesRasterizerAndSupportsOverlaysProgressAndFallback() {
        val store = fixtureStore()
        val key = "sight-eiffel-tower"
        val sizePx = 64

        val raster = PlaceArtRasterizer.bitmap(
            artKey = key,
            state = InkState.GO_AGAIN,
            sizePx = sizePx,
            darkTheme = false,
            rarity = RarityTier.LEGENDARY,
            postmark = Postmark("PARIS", "2026"),
            progress = 1f,
            store = store
        )

        val scene = ImageComposeScene(sizePx, sizePx, density = Density(1f, 1f)) {
            CompositionLocalProvider(LocalPlaceArtStore provides store) {
                PlaceArt(
                    artKey = key,
                    category = CollectibleCategory.MONUMENT,
                    state = InkState.GO_AGAIN,
                    size = sizePx.dp,
                    rarity = RarityTier.LEGENDARY,
                    postmark = Postmark("PARIS", "2026"),
                    progress = 1f,
                    darkTheme = false
                )
            }
        }
        val composeHash = try {
            scene.render(0L).use { image ->
                sha256(image.toComposeImageBitmap())
            }
        } finally {
            scene.close()
        }
        assertEquals(sha256(raster), composeHash, "Composable PlaceArt and PlaceArtRasterizer must match pixel-for-pixel")

        // Progress ink-in: 0f, 0.5f, 1f produce distinct frames.
        val p0 = sha256(PlaceArtRasterizer.bitmap(key, InkState.INKED, 64, progress = 0f, store = store))
        val p50 = sha256(PlaceArtRasterizer.bitmap(key, InkState.INKED, 64, progress = 0.5f, store = store))
        val p100 = sha256(PlaceArtRasterizer.bitmap(key, InkState.INKED, 64, progress = 1f, store = store))
        assertEquals(3, setOf(p0, p50, p100).size, "Ink-in progress 0 / 0.5 / 1 should differ")

        // Missing art renders a non-empty category emblem placeholder in a dashed frame.
        val missingMonument = PlaceArtRasterizer.bitmap(
            artKey = "sight-does-not-exist",
            state = InkState.INKED,
            sizePx = 48,
            category = CollectibleCategory.MONUMENT,
            store = store
        )
        val missingPeak = PlaceArtRasterizer.bitmap(
            artKey = "sight-does-not-exist",
            state = InkState.INKED,
            sizePx = 48,
            category = CollectibleCategory.MOUNTAIN_PEAK,
            store = store
        )
        assertTrue(nonTransparentPixelCount(missingMonument) > 0)
        assertNotEquals(sha256(missingMonument), sha256(missingPeak))

        // CollectorMark.Place renders cleanly via CollectorArtwork.
        val markScene = ImageComposeScene(64, 64, density = Density(1f, 1f)) {
            CompositionLocalProvider(LocalPlaceArtStore provides store) {
                CollectorArtwork(
                    mark = CollectorMark.Place(artKey = key, state = InkState.INKED, size = 64.dp),
                    palette = CollectorPalette(
                        top = androidx.compose.ui.graphics.Color(0xFF101820),
                        bottom = androidx.compose.ui.graphics.Color(0xFF18222E),
                        accent = androidx.compose.ui.graphics.Color(0xFFF2A100)
                    )
                )
            }
        }
        try {
            markScene.render(0L).use { image ->
                assertEquals(64, image.width)
                assertEquals(64, image.height)
            }
        } finally {
            markScene.close()
        }
    }

    @Test
    fun compactLandmarksRetainTheirEssentialVisualFeatures() {
        val store = fixtureStore()
        for (size in listOf(24, 48)) {
            val scale = size / 24
            fun sample(bitmap: ImageBitmap, x: Int, y: Int): Int {
                val pixels = IntArray(size * size)
                bitmap.readPixels(pixels)
                return pixels[(y * scale + scale / 2) * size + x * scale + scale / 2]
            }
            fun alpha(pixel: Int): Int = pixel ushr 24
            fun brightness(pixel: Int): Int = ((pixel shr 16) and 255) + ((pixel shr 8) and 255) + (pixel and 255)
            for (state in listOf(InkState.GHOST, InkState.INKED)) {
                val eiffel = PlaceArtRasterizer.bitmap("sight-eiffel-tower", state, size, store = store)
                assertTrue(alpha(sample(eiffel, 12, 19)) < 32, "Eiffel arch must remain open at $size dp ($state)")
                assertTrue(alpha(sample(eiffel, 7, 19)) > 180, "Eiffel left leg must remain visible")
                assertTrue(alpha(sample(eiffel, 16, 19)) > 180, "Eiffel right leg must remain visible")
                val mountain = PlaceArtRasterizer.bitmap("sight-matterhorn", state, size, store = store)
                // Sample the broad snow face and outer shaded ridge, not an individual snow streak.
                val left = sample(mountain, 10, 13)
                val right = sample(mountain, 15, 13)
                assertTrue(alpha(left) > 180 && alpha(right) > 180, "Matterhorn faces must remain visible")
                assertTrue(kotlin.math.abs(brightness(left) - brightness(right)) > 45,
                    "Matterhorn must retain contrasting faces rather than a flat triangle at $size dp ($state)")
                val taj = PlaceArtRasterizer.bitmap("unesco-0252", state, size, store = store)
                val entrance = sample(taj, 12, 15)
                val marble = sample(taj, 9, 12)
                assertTrue(alpha(entrance) > 180 && alpha(marble) > 180)
                assertTrue(brightness(marble) - brightness(entrance) > 90,
                    "Taj Mahal central entrance must be distinct from marble at $size dp ($state)")
                // At the level of the rear shafts, all four towers are separated
                // from the central building by actual transparent pixels.
                val pixels = IntArray(size * size)
                taj.readPixels(pixels)
                val y = size * 13 / 24
                val runs = (0 until size).fold(0 to false) { (count, inside), x ->
                    val filled = alpha(pixels[y * size + x]) >= 128
                    (count + if (filled && !inside) 1 else 0) to filled
                }.first
                assertEquals(5, runs, "Expected four separate minarets and one central building at $size dp ($state)")
            }
        }
    }


    @Test
    fun publishedArtRendersWhileUnpublishedKeysRespectHiddenPlaceholderPolicy() {
        val store = fixtureStore()
        fun render(key: String?): String {
            val scene = ImageComposeScene(96, 96, density = Density(1f, 1f)) {
                CompositionLocalProvider(LocalPlaceArtStore provides store) {
                    if (key != null) PlaceArt(key, CollectibleCategory.MONUMENT, InkState.GHOST, 96.dp,
                        reducedMotion = true, showMissingArt = false)
                }
            }
            return try {
                scene.render(0L).use { sha256(it.toComposeImageBitmap()) }
            } finally {
                scene.close()
            }
        }
        val empty = render(null)
        assertEquals(empty, render("sight-unpublished"))
        val hashes = listOf("sight-eiffel-tower", "sight-matterhorn", "sight-taj-mahal").map { key ->
            render(key).also { assertNotEquals(empty, it, "Published art did not render for $key") }
        }
        assertEquals(3, hashes.toSet().size, "Published place art must not collapse to the same placeholder")
    }

    private fun locateFixturesDir(): File =
        listOf(File("catalogue-art/places/fixtures"), File("../catalogue-art/places/fixtures"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate catalogue-art/places/fixtures from ${File(".").absolutePath}")

    private fun locateBundledArtDir(): File =
        listOf(
            File("src/commonMain/composeResources/files/art"),
            File("composeApp/src/commonMain/composeResources/files/art")
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate composeResources/files/art from ${File(".").absolutePath}")

    private fun nonTransparentPixelCount(bitmap: ImageBitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(pixels)
        return pixels.count { (it ushr 24) != 0 }
    }

    private fun sha256(bitmap: ImageBitmap): String {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(pixels)
        val bytes = ByteArray(pixels.size * 4)
        for (i in pixels.indices) {
            val px = pixels[i]
            val o = i * 4
            bytes[o] = (px and 0xFF).toByte()
            bytes[o + 1] = ((px ushr 8) and 0xFF).toByte()
            bytes[o + 2] = ((px ushr 16) and 0xFF).toByte()
            bytes[o + 3] = ((px ushr 24) and 0xFF).toByte()
        }
        return sha256Bytes(bytes)
    }

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
