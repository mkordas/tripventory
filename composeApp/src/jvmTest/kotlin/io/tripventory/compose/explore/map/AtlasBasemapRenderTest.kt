package io.tripventory.compose.explore.map

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.explore.GeoPoint
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertTrue

/** Renders the real bundled atlas. Pictures go to `build/atlas` for a look by eye. */
class AtlasBasemapRenderTest {
    private fun sight(slug: String) = UUID.nameUUIDFromBytes("TRIPVENTORY_SIGHT:$slug".toByteArray()).toString()

    private fun render(
        name: String, lat: Double, lon: Double, zoom: Double, dark: Boolean = false, language: String = "pl",
        width: Int = 412, height: Int = 780, density: Float = 2f, countries: Set<String> = emptySet(), visited: Set<String> = emptySet(),
    ): androidx.compose.ui.graphics.ImageBitmap {
        val camera = MapCameraState(GeoPoint(lat, lon), zoom)
        val pixels = IntSize((width * density).toInt(), (height * density).toInt())
        camera.updateViewport(pixels, density)
        val scene = ImageComposeScene(pixels.width, pixels.height, Density(density)) {
            MaterialTheme(if (dark) darkColorScheme() else lightColorScheme()) {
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
            while (calm < 12 && time < 400) {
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
        render("poland", 51.8, 19.5, 6.0, visited = setOf(sight("vistula"), sight("sniardwy")))
        render("alps-dark", 46.3, 9.5, 6.6, dark = true, visited = setOf(sight("lake-como")))
        render("warsaw", 52.17, 20.97, 9.6)
    }

    @Test
    fun wideViews() {
        render("desktop-dark", 30.0, 40.0, 2.6, dark = true, width = 1400, height = 860, density = 1f, language = "en", countries = setOf("IND", "EGY"), visited = setOf(sight("nile"), sight("ganges")))
        val sea = render("atlantic", 30.0, -45.0, 5.0, width = 500, height = 400, density = 1f).toPixelMap()
        val colour = sea[250, 300]
        assertTrue(colour.blue > colour.red, "The ocean is blue: ${Integer.toHexString(colour.toArgb())}")
        val sahara = render("sahara", 23.0, 5.0, 5.0, width = 500, height = 400, density = 1f).toPixelMap()
        assertTrue((0 until 400 step 20).count { y -> sahara[100, y].red > sahara[100, y].blue } > 15, "The desert is sand, not water")
    }
}
