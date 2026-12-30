package io.tripventory.compose.globe

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uses a small synthetic picture: red ahead, green at the right wing. */
@OptIn(InternalComposeUiApi::class)
class GlobeCraftTest {
    init { registerSkikoComposeImplementation() }

    private val file = "test-0123456789ab.webp"
    private val manifest = """{"version":1,"sprites":{"test":{"file":"$file","units":1.0,"dp":40}},"types":{"A388":"test","B744":"gone"},"kinds":{"PLANE":"test"}}"""
    private val picture = Bitmap().run {
        allocN32Pixels(64, 64)
        erase(0)
        for (y in 0..15) for (x in 24..39) erase(0xFFFF0000.toInt(), org.jetbrains.skia.IRect.makeXYWH(x, y, 1, 1))
        for (y in 24..39) for (x in 48..63) erase(0xFF00FF00.toInt(), org.jetbrains.skia.IRect.makeXYWH(x, y, 1, 1))
        checkNotNull(Image.makeFromBitmap(this).encodeToData(EncodedImageFormat.PNG)).bytes
    }

    private fun load(wanted: Set<Pair<GlobeTravellerKind, String?>>, text: String? = manifest, bytes: ByteArray? = picture, asked: MutableList<String> = ArrayList()) =
        runBlocking { GlobeCraft.load(wanted) { name -> asked += name; if (name == GlobeCraft.MANIFEST) text?.encodeToByteArray() else bytes } }

    @Test
    fun aRecordedTypeWinsAndOnlyNeededPicturesAreRead() {
        val asked = ArrayList<String>()
        val craft = assertNotNull(load(setOf(GlobeTravellerKind.WIDE_PLANE to "A388", GlobeTravellerKind.PLANE to null, GlobeTravellerKind.SHIP to null), asked = asked))
        assertEquals(listOf(GlobeCraft.MANIFEST, file), asked)
        assertNotNull(craft.of(GlobeTravellerKind.WIDE_PLANE, "A388"))
        assertNotNull(craft.of(GlobeTravellerKind.PLANE, "ZZZZ"), "An unknown type gets the picture of its class")
        assertNull(craft.of(GlobeTravellerKind.WIDE_PLANE, "B744"), "A type without a picture falls back to the silhouette")
        assertNull(craft.of(GlobeTravellerKind.SHIP, null))
    }

    @Test
    fun anythingWrongMeansSilhouettes() {
        val plane = setOf<Pair<GlobeTravellerKind, String?>>(GlobeTravellerKind.PLANE to null)
        assertNull(load(plane, text = null))
        assertNull(load(plane, text = "<!DOCTYPE html>"))
        assertNull(load(plane, text = manifest.replace("\"version\":1", "\"version\":2")))
        assertNull(load(plane, text = manifest.replace(file, "../../secret.webp")))
        assertNull(load(plane, bytes = null))
        assertNull(load(plane, bytes = byteArrayOf(1, 2, 3)))
    }

    @Test
    fun theNosePointsAlongTheRouteAndTheRightWingIsAtItsRight() {
        val craft = load(setOf(GlobeTravellerKind.PLANE to null))
        val view = GlobeView(GlobeCameraPose(GlobeVector.of(0.0, 0.0), 0.5), Size(200f, 200f))
        val at = GlobeVector.of(0.0, 0.0)
        val image = ImageBitmap(200, 200)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(200f, 200f)) {
            with(GlobeFilmPainter()) { drawTraveller(view, GlobeTraveller(at, GlobeVector.of(0.0, 1.0) - at, GlobeTravellerKind.PLANE), GlobeTheme.NIGHT.palette, craft) }
        }
        val pixels = image.toPixelMap()
        fun middle(of: (Color) -> Boolean) = (0 until 200).flatMap { y -> (0 until 200).filter { x -> pixels[x, y].let { it.alpha > 0.5f && of(it) } }.map { it to y } }
            .also { assertTrue(it.isNotEmpty()) }.let { all -> all.map { it.first }.average() to all.map { it.second }.average() }
        val nose = middle { it.red > 0.8f && it.green < 0.3f }
        val wing = middle { it.green > 0.8f && it.red < 0.3f }
        // Flying east: the nose at the right of the picture, the right wing towards the south.
        assertTrue(nose.first > 110 && nose.second in 97.0..103.0, "$nose")
        assertTrue(wing.second > 110 && wing.first in 97.0..103.0, "$wing")
    }
}
