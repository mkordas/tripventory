@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package io.tripventory.compose.explore.map

import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.tripventory.shared.explore.GeoPoint
import java.io.File
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AtlasTilesTest {
    private val folder = File("src/commonMain/composeResources/files/atlas")
    private fun bytes(path: String) = folder.resolve(path).readBytes()

    @BeforeTest fun setup() { registerSkikoComposeImplementation() }

    @Test
    fun theIndexNamesExactlyTheBundledTilesAndAllAreSmall() {
        val listed = folder.resolve("index.txt").readLines().filter { it.isNotBlank() }
        val files = folder.walk().filter { it.isFile && it.name != "index.txt" }.toList()
        assertEquals(files.map { it.relativeTo(folder).invariantSeparatorsPath }.sorted(), listed.sorted())
        assertTrue(files.all { it.length() <= 512 * 1024 })
        assertTrue(files.sumOf { it.length() } < 20_000_000, "The owner's budget is 20 MB")
    }

    @Test
    fun everyVectorTileCanBeRead() {
        val files = folder.resolve("vector").listFiles().orEmpty().filter { it.name.startsWith("v") }
        assertTrue(files.size > 150)
        for (file in files) assertTrue(decodeAtlasLines(file.readBytes()).isNotEmpty(), file.name)
        var cities = 0
        var runways = 0
        for (file in folder.resolve("vector").listFiles().orEmpty().filter { it.name.startsWith("p") }) {
            val points = decodeAtlasPoints(file.readBytes())
            cities += points.cities.size
            runways += points.runways.size
            val steps = 0f..ATLAS_TILE_EXTENT.toFloat()
            assertTrue(points.cities.all { it.x in steps && it.y in steps && it.name.base.isNotBlank() }, file.name)
        }
        assertTrue(cities > 100_000 && runways > 17_000, "$cities cities, $runways runways")
    }

    @Test
    fun warsawIsACapitalWithItsNameInEveryLanguage() {
        val x = MapCameraState.lonToMercatorX(21.01) * 16
        val y = MapCameraState.latToMercatorY(52.23) * 16
        val warsaw = assertNotNull(
            decodeAtlasPoints(bytes("vector/p16-${x.toInt()}-${y.toInt()}.bin")).cities.firstOrNull { it.capital && it.name.of("pl") == "Warszawa" },
        )
        assertEquals("Warschau", warsaw.name.of("de"))
        assertEquals("Varsovie", warsaw.name.of("fr"))
        assertEquals((y - y.toInt()) * ATLAS_TILE_EXTENT, warsaw.y.toDouble(), 30.0)
        assertTrue(showsCity(warsaw, 4.0) && !showsCity(warsaw, 2.0))
    }

    @Test
    fun visitedWatersAreFoundByTheirCatalogueIdentity() {
        fun id(key: String) = UUID.nameUUIDFromBytes("TRIPVENTORY_SIGHT:$key".toByteArray()).toString()
        val waters = decodeAtlasWaters(bytes("vector/waters.bin"))
        assertEquals(276, waters.size)
        assertEquals(waters.size + 2, waters.flatMap { it.ids }.toSet().size)
        val thames = waters.single { id("thames") in it.ids }
        assertTrue(!thames.lake && thames.path != null)
        assertEquals(setOf(id("lake-baikal"), id("754")), waters.single { id("754") in it.ids }.ids.toSet())
        // Too small for the source: a point, not an invented shore.
        val bled = waters.single { id("lake-bled") in it.ids }
        assertEquals(null, bled.path)
        assertEquals(1, bled.points.size)
        // The source gives Maggiore the identity of Como.
        val como = waters.single { id("lake-como") in it.ids }.path!!.getBounds()
        val maggiore = waters.single { id("lake-maggiore") in it.ids }.path!!.getBounds()
        assertFalse(como.overlaps(maggiore))
    }

    @Test
    fun aCutIsNoCoast() {
        val edge = ATLAS_TILE_EXTENT + 24
        assertTrue(isTileCut(-24, 10, -24, 900) && isTileCut(5, edge, 70, edge))
        assertFalse(isTileCut(-24, 10, 30, 10) || isTileCut(0, 0, 0, 90))
    }

    @Test
    fun foreignOrCutFilesAreRefused() {
        assertFailsWith<IllegalArgumentException> { decodeAtlasLines("TVC2 something".encodeToByteArray()) }
        assertFailsWith<Exception> { decodeAtlasLines(bytes("vector/v4-2-1.bin").copyOf(500)) }
    }

    @Test
    fun thePlanGrowsWithTheZoomAndRestsUnderAnotherMap() {
        fun plan(zoom: Double, density: Float = 3f, covered: Boolean = false): AtlasPlan {
            val camera = MapCameraState(GeoPoint(50.0, 20.0), zoom).apply { updateViewport(androidx.compose.ui.unit.IntSize(1080, 1800), density) }
            return AtlasPlan.of(camera.zoom, density, camera.worldSizePx, covered)
        }
        assertEquals(AtlasKind.WORLD_1, plan(1.0).world)
        assertFalse(plan(3.0).near)
        assertTrue(plan(6.0).near && plan(6.0).lines == AtlasKind.LINES_NEAR && plan(6.0).points)
        assertEquals(listOf(AtlasKind.WORLD_2), plan(9.0, covered = true).kinds())
    }

    @Test
    fun aViewAcrossTheDateLineAsksForBothSides() {
        val camera = MapCameraState(GeoPoint(0.0, 180.0), 4.0).apply { updateViewport(androidx.compose.ui.unit.IntSize(800, 400), 1f) }
        val tiles = visibleAtlasTiles(camera, AtlasKind.LINES_NEAR, 800f, 400f)
        assertTrue(tiles.any { it.first.column == 15 } && tiles.any { it.first.column == 0 })
        assertEquals(2, tiles.map { it.second }.toSet().size)
    }
}
