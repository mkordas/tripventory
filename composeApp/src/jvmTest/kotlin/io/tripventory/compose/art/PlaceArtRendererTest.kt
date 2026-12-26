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
import kotlinx.coroutines.test.runTest
import kotlin.test.assertSame
import kotlin.test.assertNotSame
import java.security.MessageDigest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PlaceArtRendererTest {
    private val productionKeys = listOf("sight-eiffel-tower", "sight-matterhorn", "unesco-0252")

    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    private fun productionSourceStore(): PlaceArtStore {
        val dir = locateProductionDir()
        val drawings = productionKeys.map { key ->
            val file = File(dir, "$key.svg")
            assertTrue(file.isFile, "Missing production SVG: ${file.absolutePath}")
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
    fun bundledPackMatchesCompiledProductionDrawings() = runTest {
        val artDir = locateBundledArtDir()
        val indexFile = File(artDir, PlaceArtPackIndex.INDEX_FILE_NAME)
        assertTrue(indexFile.isFile, "Expected compiled pack index at ${indexFile.absolutePath}")
        val index = PlaceArtPackIndex.decode(indexFile.readBytes())
        assertEquals(productionKeys, index.artKeys())
        val compiled = PlaceArtPack.write(productionKeys.map { key ->
            PlaceArtSvgSubset.parse(key, File(locateProductionDir(), "$key.svg").readText(Charsets.UTF_8))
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
        for (key in productionKeys) {
            assertNotNull(store.getSyncOrNull(key), "Default bundled store should resolve '$key'")
        }
        val taj = assertNotNull(store.getSyncOrNull("unesco-0252"))
        for (alias in listOf("sight-taj-mahal", "unesco-252", "unesco-0252")) {
            val coldStore = PlaceArtStore(BundledPlaceArtByteSource)
            assertEquals(taj, coldStore.get(alias), "Cold async lookup: $alias")
            assertEquals(taj, PlaceArtStore(BundledPlaceArtByteSource).getSyncOrNull(alias), "Cold sync lookup: $alias")
            assertSame(store.getSyncOrNull("unesco-0252"), store.getSyncOrNull(alias), "Cached lookup: $alias")
            assertSame(
                store.mapGlyph("unesco-0252", InkState.INKED, 36, true),
                assertNotNull(store.mapGlyph(alias, InkState.INKED, 36, true)),
                "Map raster cache must share the drawing: $alias"
            )
        }
    }

    @Test
    fun fixedMaterialsUseThemeColorsAndRespectPaperTintedGhostState() {
        val materials = listOf(
            Triple("t-foliage", 0xFF78985C.toInt(), 0xFF587743.toInt()),
            Triple("t-brick", 0xFF94503F.toInt(), 0xFF783F30.toInt())
        )
        fun channel(argb: Int, shift: Int): Int = (argb ushr shift) and 255
        for ((token, darkColor, paperColor) in materials) {
            val drawing = PlaceArtSvgSubset.parse(
                token,
                """<svg viewBox="0 0 96 96" data-accents="copper,sand">
                    <g id="subject"><rect x="12" y="12" width="72" height="72" class="$token"/></g>
                </svg>"""
            )
            for ((dark, expected) in listOf(true to darkColor, false to paperColor)) {
                fun centerPixel(state: InkState): Int {
                    val bitmap = PlaceArtRasterizer.renderDrawing(drawing, state, 48, darkTheme = dark, lod = ArtLod.ICON)
                    val pixels = IntArray(48 * 48)
                    bitmap.readPixels(pixels)
                    return pixels[24 * 48 + 24]
                }
                assertEquals(expected, centerPixel(InkState.INKED))
                val ghost = centerPixel(InkState.GHOST)
                assertEquals(255, ghost ushr 24)
                val grey = channel(expected, 16) * 0.2126 +
                    channel(expected, 8) * 0.7152 + channel(expected, 0) * 0.0722
                val paper = if (dark) 0xFF1C2128.toInt() else 0xFFF7F4EC.toInt()
                for (shift in listOf(16, 8, 0)) {
                    val tinted = grey * 0.80 + channel(paper, shift) * 0.20
                    assertTrue(kotlin.math.abs(channel(ghost, shift) - tinted) <= 1.0,
                        "Ghost must retain the existing paper tint: $token, dark=$dark, channel=$shift")
                }
            }
        }
    }

    @Test
    fun goldenRendersAcrossThreeLodsFourStatesAndLightDarkAreDeterministicAndDistinct() {
        val store = productionSourceStore()
        val lodSizes = listOf(ArtLod.GLYPH to 24, ArtLod.ICON to 48, ArtLod.PLATE to 128)

        for (key in productionKeys) {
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
        val store = productionSourceStore()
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

        // Missing art renders a non-empty, intentional category tile.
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
        val store = productionSourceStore()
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
        val store = productionSourceStore()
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

    @Test
    fun mapGlyphCacheReusesCanonicalAliasesAndSeparatesStateThemeAndSize() = runTest {
        val store = productionSourceStore()
        val first = assertNotNull(store.mapGlyph("unesco-0252", InkState.INKED, 24, true))
        assertSame(first, store.mapGlyph("sight-taj-mahal", InkState.INKED, 24, true))
        val outlined = assertNotNull(store.mapGlyph("unesco-0252", InkState.INKED, 24, true, outlined = true))
        assertNotSame(first, outlined)
        assertSame(outlined, store.mapGlyph("sight-taj-mahal", InkState.INKED, 24, true, outlined = true))
        assertNotSame(first, store.mapGlyph("unesco-0252", InkState.GHOST, 24, true))
        assertNotSame(first, store.mapGlyph("unesco-0252", InkState.INKED, 48, true))
        assertNotSame(first, store.mapGlyph("unesco-0252", InkState.INKED, 24, false))
        store.onLowMemory()
        assertNotSame(first, store.mapGlyph("unesco-0252", InkState.INKED, 24, true))
    }

    @Test
    fun inkAnimationStartsAtMutedArtworkAndPreservesDetails() {
        val store = productionSourceStore()
        for (key in productionKeys) {
            for (size in listOf(24, 48, 128)) {
                val ghost = PlaceArtRasterizer.bitmap(key, InkState.GHOST, size, store = store)
                val start = PlaceArtRasterizer.bitmap(key, InkState.INKED, size, progress = 0f, store = store)
                assertEquals(sha256(ghost), sha256(start), "$key at $size px must start at its actual ghost state")
                val end = PlaceArtRasterizer.bitmap(key, InkState.INKED, size, store = store)
                assertNotEquals(sha256(start), sha256(end))
            }
        }
    }

    @Test
    fun packagedSignatureArtMatchesPinnedPixelsAndRendersContactSheet() {
        val source = BundledPlaceArtByteSource
        val output = File("build/reports/tests/place-art/evidence/signature-contact-sheet.png")
        PlaceArtContactSheetGenerator.generateProduction(source, output)

        val expected = File(locateProductionDir(), "dark-render-sha256.tsv").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.drop(1)
        val store = PlaceArtStore(source)
        val actual = buildList {
            for (key in productionKeys) {
                val drawing = assertNotNull(store.getSyncOrNull(key), "Missing packaged art for $key")
                for (state in listOf(InkState.GHOST, InkState.INKED)) {
                    for (size in listOf(24, 36, 48, 128)) {
                        val lod = if (size == 36) ArtLod.GLYPH else ArtLod.forSizePx(size)
                        val bitmap = PlaceArtRasterizer.renderDrawing(drawing, state, size, lod = lod)
                        add("$key\t${state.name}\t$size\t${sha256(bitmap)}")
                    }
                }
            }
        }
        assertEquals(expected, actual, "Packaged signature artwork pixels differ from the protected render baseline")
    }

    @Test
    fun detailArtworkCanUseCardSurfaceWithoutASecondPlate() {
        val store = productionSourceStore()
        val sizePx = 128
        fun render(background: Boolean): IntArray {
            val scene = ImageComposeScene(sizePx, sizePx, density = Density(1f, 1f)) {
                CompositionLocalProvider(LocalPlaceArtStore provides store) {
                    PlaceArt(
                        artKey = "sight-matterhorn",
                        category = CollectibleCategory.MOUNTAIN_PEAK,
                        state = InkState.INKED,
                        size = sizePx.dp,
                        plateBackground = background,
                    )
                }
            }
            return try {
                scene.render(0L).use { image ->
                    IntArray(sizePx * sizePx).also { image.toComposeImageBitmap().readPixels(it) }
                }
            } finally {
                scene.close()
            }
        }
        val integrated = render(false)
        val framed = render(true)
        val top = sizePx * 2 + sizePx / 2
        assertEquals(0, integrated[top] ushr 24)
        assertTrue(framed[top] ushr 24 > 200)
        assertTrue(integrated.count { it ushr 24 > 200 } > 500, "Integrated art still contains the mountain")
    }

    private fun locateProductionDir(): File =
        listOf(File("catalogue-art/places/production"), File("../catalogue-art/places/production"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate catalogue-art/places/production from ${File(".").absolutePath}")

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
