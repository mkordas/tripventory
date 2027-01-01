package io.tripventory.compose.explore.map

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.explore.GeoPoint
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Renders the real bundled atlas. Pictures go to `build/atlas` for a look by eye. */
class AtlasBasemapRenderTest {
    private fun sight(slug: String) = sightId(slug)

    private fun render(
        name: String, lat: Double, lon: Double, zoom: Double, language: String = "pl",
        width: Int = 412, height: Int = 780, density: Float = 2f, countries: Set<String> = emptySet(), visited: Set<String> = emptySet(),
    ): androidx.compose.ui.graphics.ImageBitmap {
        val camera = MapCameraState(GeoPoint(lat, lon), zoom)
        val pixels = IntSize((width * density).toInt(), (height * density).toInt())
        camera.updateViewport(pixels, density)
        val thread = OneThread()
        val scene = ImageComposeScene(pixels.width, pixels.height, Density(density), coroutineContext = thread) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag(language))) {
                    AtlasBasemap(camera, visitedCountryKeys = countries, visitedPlaceIds = visited, modifier = Modifier.size(width.dp, height.dp))
                }
            }
        }
        try {
            var time = 0L
            var calm = 0
            var last: ByteArray? = null
            // Tiles are read in the background: render until nothing new has appeared for a while.
            while (calm < 20 && time < 600) {
                thread.run()
                val bytes = scene.render(time++ * 16_000_000L).toComposeImageBitmap().toPixelMap().buffer.contentHashCode().toString().encodeToByteArray()
                calm = if (last.contentEquals(bytes)) calm + 1 else 0
                last = bytes
                Thread.sleep(25)
            }
            val image = scene.render(time * 16_000_000L)
            File("build/atlas").apply { mkdirs() }.resolve("$name.png").writeBytes(checkNotNull(image.encodeToData()).bytes)
            return image.toComposeImageBitmap()
        } finally {
            scene.close()
        }
    }

    @Test
    fun phoneViews() {
        render("world", 25.0, 15.0, 1.6)
        render("europe", 49.0, 14.0, 4.2, countries = setOf("POL", "ITA", "HRV"), visited = setOf(sight("vistula"), sight("danube"), sight("lake-balaton")))
        render("amazon", -4.5, -62.0, 4.6, visited = setOf(sight("amazon"), sight("madeira-river")))
        render("india", 27.0, 88.0, 4.4, visited = setOf(sight("ganges")))
        render("poland-south", 50.6, 20.0, 7.6, visited = setOf(sight("vistula")))
        render("england", 52.6, -1.6, 6.9, visited = setOf(sight("thames")))
        render("italy", 44.2, 11.0, 6.9)
        render("germany", 50.3, 10.0, 6.6, visited = setOf(sight("rhine")))
        render("poland", 51.8, 19.5, 6.0, visited = setOf(sight("vistula"), sight("sniardwy")))
        render("alps", 46.3, 9.5, 6.6, visited = setOf(sight("lake-como")))
        render("warsaw", 52.17, 20.97, 9.6)
    }

    @Test
    fun wideViews() {
        render("desktop", 30.0, 40.0, 2.6, width = 1400, height = 860, density = 1f, language = "en", countries = setOf("IND", "EGY"), visited = setOf(sight("nile"), sight("ganges")))
        val sea = render("atlantic", 30.0, -45.0, 5.0, width = 500, height = 400, density = 1f).toPixelMap()
        val colour = sea[250, 300]
        assertTrue(colour.blue > colour.red, "The ocean is blue: ${Integer.toHexString(colour.toArgb())}")
        val delta = render("nile-delta", 30.6, 31.2, 5.0, width = 500, height = 400, density = 1f).toPixelMap()
        assertTrue((150 until 350 step 4).any { x -> (120 until 280 step 4).any { y -> delta[x, y].let { it.red > 0.7f && it.red > it.blue + 0.2f } } }, "The delta shines gold")
    }

    /** The equator is an edge of four kinds of tiles and runs through Lake Victoria. */
    @Test
    fun tilesMeetWithoutASeam() {
        for (zoom in listOf(6.37, 7.53)) {
            val lake = render("seam-$zoom", 0.0, 33.15, zoom, width = 300, height = 300).toPixelMap()
            for (x in listOf(298, 301, 304)) for (y in 296..304) {
                val a = lake[x, y]
                val b = lake[x, 312]
                assertTrue(kotlin.math.abs(a.red - b.red) + kotlin.math.abs(a.green - b.green) + kotlin.math.abs(a.blue - b.blue) < 0.03f, "zoom $zoom, $x/$y: $a beside $b")
            }
        }
    }
}
