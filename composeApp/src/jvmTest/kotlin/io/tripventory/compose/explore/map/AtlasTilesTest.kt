@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package io.tripventory.compose.explore.map

import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.tripventory.shared.explore.GeoPoint
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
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
        fun id(key: String) = sightId(key)
        val waters = decodeAtlasWaters(bytes("vector/waters.bin"))
        assertEquals(276, waters.size)
        assertEquals(waters.size + 2, waters.flatMap { it.ids }.toSet().size)
        // Identities read from a real database, not computed here.
        val baikal = "31a8827b-ac27-3369-2223-511ec7d8ebfb"
        for (real in listOf("ad7fa170-0c29-e905-02d1-ac25d5160108", "3445fd7d-576f-663e-4c94-14bcca8cb6ec", baikal, "71b62c58-d029-5d61-629c-c3c0a10ca791")) {
            assertEquals(1, waters.count { real in it.ids }, real)
        }
        assertEquals("ad7fa170-0c29-e905-02d1-ac25d5160108", id("danube"))
        val thames = waters.single { id("thames") in it.ids }
        assertTrue(!thames.lake && thames.reaches.isNotEmpty())
        // A database older than the lake albums knows the lake as a UNESCO site of its own.
        val site = UUID.nameUUIDFromBytes("UNESCO_WHC:SITE:754".toByteArray()).toString()
        assertEquals(setOf(baikal, site), waters.single { baikal in it.ids }.ids.toSet())
        // Too small for the source: a point, not an invented shore.
        val bled = waters.single { id("lake-bled") in it.ids }
        assertTrue(bled.reaches.isEmpty())
        assertEquals(1, bled.points.size)
        // The source gives Maggiore the identity of Como.
        val como = waters.single { id("lake-como") in it.ids }.reaches.single().part.box
        val maggiore = waters.single { id("lake-maggiore") in it.ids }.reaches.single().part.box
        assertFalse(como.overlaps(maggiore))
    }

    @Test
    fun watersKeepTheirNaturalColour() {
        val waters = decodeAtlasWaters(bytes("vector/waters.bin"))
        fun tone(slug: String) = waters.single { sightId(slug) in it.ids }.tone
        assertEquals(
            listOf(WaterTone.SILT, WaterTone.TEA, WaterTone.OCHRE, WaterTone.EMERALD, WaterTone.MILKY, WaterTone.ROSE, WaterTone.GREEN, WaterTone.BLUE),
            listOf("amazon", "rio-negro", "yellow-river", "soca", "lake-pukaki", "lake-hillier", "danube", "lake-baikal").map(::tone),
        )
        // The same colours lie in the map tiles, and the rank beside them is still a rank.
        val x = (MapCameraState.lonToMercatorX(-60.0) * 16).toInt()
        val y = (MapCameraState.latToMercatorY(-3.0) * 16).toInt()
        val rivers = decodeAtlasLines(bytes("vector/v16-$x-$y.bin")).filter { it.layer == AtlasLayer.RIVER }
        assertTrue(rivers.map { it.tone }.containsAll(listOf(WaterTone.SILT, WaterTone.TEA, WaterTone.BLUE)))
        assertTrue(rivers.all { it.rank <= 12 })
    }

    @Test
    fun aRiverGrowsFromItsSourceToItsMouth() {
        val waters = decodeAtlasWaters(bytes("vector/waters.bin"))
        fun widths(slug: String) = waters.single { sightId(slug) in it.ids }.reaches.map { it.widthM }
        val vistula = widths("vistula")
        assertTrue(vistula.min() < 50f && vistula.max() in 180f..400f && vistula.size >= 4, "$vistula")
        assertTrue(widths("amazon").max() > 2000f && widths("amazon").max() > widths("danube").max() && widths("danube").max() > widths("thames").max())
        // Close by the true width, from afar a symbol that keeps the order and never vanishes.
        assertEquals(20f, riverWidth(200f, 14.0, 10.0), 1f)
        assertTrue(riverWidth(3000f, 3.0, 19_000.0) > 2 * riverWidth(200f, 3.0, 19_000.0))
        assertTrue(riverWidth(5f, 3.0, 19_000.0) >= 0.35f)
    }

    @Test
    fun riversComeUpGraduallyAndBigOnesFirst() {
        val zooms = (10..120).map { it / 10.0 }
        for (rank in 1..10) {
            val strength = zooms.map { riverPresence(rank, it) }
            assertEquals(0f, strength.first())
            assertTrue(strength.last() >= 0.75f)
            assertTrue(strength.zipWithNext().all { (a, b) -> b >= a && b - a < 0.15f }, "rank $rank must not pop in")
        }
        assertTrue(zooms.all { riverPresence(2, it) >= riverPresence(6, it) && riverPresence(6, it) >= riverPresence(9, it) })
    }

    @Test
    fun aVisitedWaterKeepsItsColourAndStandsOutFromTheSameWaterAtRest() {
        fun light(c: androidx.compose.ui.graphics.Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        for (tone in WaterTone.entries) assertTrue(light(tone.lit) > light(tone.calm) + 0.1f, "$tone")
        assertTrue(WaterTone.SILT.calm.red > WaterTone.BLUE.calm.red + 0.2f, "A silty river stays silty at night")
    }

    @Test
    fun fourCountriesHaveAFineNetwork() {
        for ((lat, lon) in listOf(51.0 to 20.0, 52.5 to -1.5, 44.5 to 11.0, 50.0 to 10.0)) {
            val x = (MapCameraState.lonToMercatorX(lon) * 16).toInt()
            val y = (MapCameraState.latToMercatorY(lat) * 16).toInt()
            val rivers = decodeAtlasLines(bytes("vector/v16-$x-$y.bin")).filter { it.layer == AtlasLayer.RIVER }
            assertTrue(rivers.any { it.rank >= 9 } && rivers.map { it.widthM }.toSet().size >= 6, "$lat $lon")
        }
    }

    @Test
    fun onlyWhatTheScreenCanShowIsDrawn() {
        // Partition and cutting lose nothing: every line of a busy tile is in exactly one part, and its points are the same.
        val line = IntArray(600) { if (it % 2 == 0) it * 20 else 8000 + (it % 7) }
        val parts = linesInParts(listOf(line))
        assertEquals(parts.minOf { it.box.left } to parts.maxOf { it.box.right }, 0f to 598f * 20)
        assertTrue(parts.size > 1 || linesInParts(List(20) { line }).size > 1)
        // Thinning keeps both ends, keeps steps of at least the wanted size, and leaves small shapes alone.
        val thin = thinned(line, 100)
        assertTrue(thin.size < line.size / 2)
        assertEquals(line.take(2) + line.takeLast(2), thin.take(2) + thin.takeLast(2))
        assertEquals(8, thinned(intArrayOf(0, 0, 3, 0, 3, 3, 0, 3), 64).size)
        for (dp in listOf(0.1f, 1f, 7f, 30f, 400f)) assertTrue(atlasDetail(dp) == 1 || atlasDetail(dp).toFloat() in dp * 0.5f..dp * 0.8f, "$dp")
        // A hole stays with its area.
        val ring = { at: Int, size: Int -> IntArray(80) { i -> if (i % 2 == 0) at + (if (i < 40) i / 2 * size / 20 else (80 - i) / 2 * size / 20) else at + (if (i < 40) 0 else size) } }
        val areas = List(60) { ring(it * 250, 200) } + listOf(ring(500 + 50, 60))
        val holder = areasInParts(areas).filter { it.box.left <= 550f && it.box.right >= 610f }
        assertEquals(1, holder.size)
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

/** The identity the backend gives a curated place: the bare MD5, without the version bits of a UUID. */
internal fun sightId(slug: String): String =
    BigInteger(1, MessageDigest.getInstance("MD5").digest("TRIPVENTORY_SIGHT:$slug".toByteArray())).toString(16).padStart(32, '0')
        .let { "${it.take(8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.drop(20)}" }
