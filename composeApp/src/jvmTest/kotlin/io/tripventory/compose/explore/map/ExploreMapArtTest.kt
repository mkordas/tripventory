package io.tripventory.compose.explore.map

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.tripventory.compose.art.ArtLod
import io.tripventory.compose.art.BundledPlaceArtByteSource
import io.tripventory.compose.art.InMemoryPlaceArtByteSource
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArtRasterizer
import io.tripventory.compose.art.PlaceArtStore
import io.tripventory.compose.explore.ExploreArtSupplement
import io.tripventory.compose.explore.readExploreSupplement
import io.tripventory.compose.explore.resolveExploreArtwork
import io.tripventory.shared.art.PlaceArtPack
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ExploreMapArtTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    private fun ImageBitmap.pixels(): IntArray = IntArray(width * height).also { readPixels(it) }

    @Test
    fun outlinedMapMarkersDoNotReplaceCanonicalArtAndCacheAliases() = runTest {
        val store = PlaceArtStore(BundledPlaceArtByteSource)
        val map = ExploreMapArt(store)
        val drawing = assertNotNull(store.get("unesco-0252"))
        val original = PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 48, lod = ArtLod.ICON)
        val marker = assertNotNull(map.glyph("unesco-0252", InkState.INKED, 48, true))
        assertSame(marker, map.glyph("sight-taj-mahal", InkState.INKED, 48, true))
        assertFalse(original.pixels().contentEquals(marker.pixels()), "Map contour should add visible pixels")
        assertTrue(original.pixels().contentEquals(PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, 48, lod = ArtLod.ICON).pixels()))
        assertNotSame(marker, map.glyph("unesco-0252", InkState.WANT, 48, true))
        assertNotSame(marker, map.glyph("unesco-0252", InkState.INKED, 24, true))
        assertNotSame(marker, map.glyph("unesco-0252", InkState.INKED, 48, false))
    }

    @Test
    fun cacheEvictionClearAndCanonicalLowMemoryNeverReuseStaleBitmap() = runTest {
        val store = PlaceArtStore(BundledPlaceArtByteSource)
        val map = ExploreMapArt(store, maxEntries = 1, maxBytes = 48 * 48 * 4)
        val first = assertNotNull(map.glyph("unesco-0252", InkState.GHOST, 48, true))
        assertSame(first, map.glyph("unesco-0252", InkState.GHOST, 48, true))
        map.glyph("unesco-0252", InkState.WANT, 48, true)
        val afterEviction = assertNotNull(map.glyph("unesco-0252", InkState.GHOST, 48, true))
        assertNotSame(first, afterEviction)
        store.onLowMemory()
        val afterLowMemory = assertNotNull(map.glyph("unesco-0252", InkState.GHOST, 48, true))
        assertNotSame(afterEviction, afterLowMemory)
        map.clear()
        assertNotSame(afterLowMemory, map.glyph("unesco-0252", InkState.GHOST, 48, true))
        val oversized = assertNotNull(map.glyph("unesco-0252", InkState.GHOST, 64, true))
        assertNotSame(oversized, map.glyph("unesco-0252", InkState.GHOST, 64, true))
    }

    @Test
    fun mapSupplementAliasesStayLocalAndPreferNewCanonicalPack() = runTest {
        // Pin a pack without supplemental keys instead of banning their future publication.
        val ordinary = assertNotNull(PlaceArtStore(BundledPlaceArtByteSource).get("unesco-0252"))
        val store = PlaceArtStore(InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(ordinary))))
        val map = ExploreMapArt(store)
        val petra = assertNotNull(map.glyph("sight-petra", InkState.WANT, 24, true))
        assertSame(petra, map.glyph("unesco-0326", InkState.WANT, 24, true))
        assertSame(petra, map.glyph("unesco-326", InkState.WANT, 24, true))
        assertNull(store.get("sight-petra"))
        val machu = assertNotNull(map.glyph("unesco-0274", InkState.WANT, 24, true))
        assertSame(machu, map.glyph("sight-machu-picchu", InkState.WANT, 24, true))
        assertNotSame(petra, machu)
        assertNull(map.glyph("not-an-art-key", InkState.WANT, 24, true))
        // If a future canonical pack publishes an alias, Explore must not shadow it.
        val approved = assertNotNull(readExploreSupplement(ExploreArtSupplement.PETRA)).copy(artKey = "sight-petra")
        val futureStore = PlaceArtStore(InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(approved))))
        val resolved = assertNotNull(resolveExploreArtwork(futureStore, "unesco-0326") { error("Published art must win") })
        assertEquals("sight-petra", resolved.lookupKey)
        assertFalse(resolved.supplemental)
    }
}
