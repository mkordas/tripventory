package io.tripventory.compose.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.LoadedFont
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.buildProjectedAtlas
import io.tripventory.compose.resources.Res
import io.tripventory.compose.wrapped.WrappedRenderModel
import io.tripventory.compose.wrapped.drawWrappedSlide
import io.tripventory.compose.wrapped.layoutWrappedSlide
import io.tripventory.compose.wrapped.palette
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

internal const val MOTION_FIXTURE_FPS = 30
internal val motionFixtureSwatches = listOf(0xE04030, 0x36B065, 0x3060DF, 0xF5F5F5, 0x101010)

@OptIn(ExperimentalComposeUiApi::class)
class MotionRendererTest {
    @Test
    fun previewMatchesSequentialAndRandomAccessOffscreenFrames() {
        val width = 180
        val height = 320
        val frameCount = 90
        val fixture = MotionFixture(width, height)
        val selected = mutableIntStateOf(0)
        val preview = ImageComposeScene(width, height, density = Density(1f, 1f)) {
            val measurer = rememberTextMeasurer()
            Canvas(Modifier.fillMaxSize()) { fixture.draw(this, measurer, selected.intValue, frameCount) }
        }
        val hashes = try {
            MotionFrameRaster(fixture).use { raster ->
                Bitmap().use { pixels ->
                    check(pixels.allocPixels(fixture.imageInfo))
                    val digest = MessageDigest.getInstance("SHA-256")
                    List(frameCount) { index ->
                        selected.intValue = index
                        preview.render(index * 1_000_000_000L / MOTION_FIXTURE_FPS).use { image ->
                            check(image.readPixels(pixels))
                            val expected = checkNotNull(pixels.readPixels())
                            val actual = raster.frame(index, frameCount)
                            if (!expected.contentEquals(actual)) {
                                val first = actual.indices.first { actual[it] != expected[it] }
                                val pixel = first / 4
                                val count = actual.indices.count { actual[it] != expected[it] }
                                error("Frame $index differs in $count channels. First pixel (${pixel % width}, ${pixel / width}): " +
                                    "preview=${expected.slice(pixel * 4 until pixel * 4 + 4)}, raster=${actual.slice(pixel * 4 until pixel * 4 + 4)}")
                            }
                            digest.digest(actual).toList()
                        }
                    }.also { sequential ->
                        listOf(89, 0, 47, 1, 47).forEach { index ->
                            assertEquals(sequential[index], digest.digest(raster.frame(index, frameCount)).toList())
                        }
                    }
                }
            }
        } finally {
            preview.close()
        }
        assertNotEquals(hashes.first(), hashes.last())
        assertEquals(frameCount, hashes.toSet().size)
        System.getenv("TRIPVENTORY_MOTION_ENCODER_IMAGE")?.let(::verifyMotionMp4)
    }
}

@OptIn(InternalComposeUiApi::class)
internal class MotionFixture(val width: Int, val height: Int) {
    init {
        registerSkikoComposeImplementation()
    }

    val imageInfo = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB)
    private val mapWidth = width * .8f
    private val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
    private val atlas = buildProjectedAtlas(
        listOf(WorldMapRing("fixture", floatArrayOf(-108f, 12f, -75f, 54f, 12f, 48f, 31f, 5f, -59f, -18f), -108f, 31f, -18f, 54f)),
        mapWidth, mapHeight
    )
    private val fonts = FontFamily(inter("medium", FontWeight.Medium), inter("bold", FontWeight.Bold), inter("extrabold", FontWeight.ExtraBold))
    private val model = WrappedRenderModel(
        kicker = "MOTION FIXTURE", title = "São Paulo · Łódź", titleDetail = null, heroValue = null,
        heroLabel = null, tiles = emptyList(), palette = WrappedSlideKind.COLLECTOR_CARD.palette(), badge = null,
        brand = "Tripventory"
    )

    fun draw(scope: DrawScope, measurer: TextMeasurer, frame: Int, frameCount: Int) = with(scope) {
        val layout = layoutWrappedSlide(model, measurer, size.width, size.height, Density(1f, 1f), layoutDirection, fonts)
        drawWrappedSlide(model, layout, drawTexts = true)
        translate(width * .1f, height * .42f) {
            drawPath(atlas.globePath, Color(0xFF214157))
            atlas.rings.forEach { drawPath(it.path, Color(0xFF548072)) }
            val progress = frame.toDouble() / (frameCount - 1)
            val (x, y) = WorldMapProjection.project(-95.0 + progress * 130.0, 34.0 - progress * 56.0)
            drawCircle(Color(0xFFFFC45C), width * .018f, Offset(mapWidth * x, mapHeight * y))
        }
        val swatchWidth = width * .12f
        motionFixtureSwatches.forEachIndexed { index, rgb ->
            drawRect(Color(0xFF000000L or rgb.toLong()), Offset(width * .2f + swatchWidth * index, height * .75f), Size(swatchWidth, height * .1f))
        }
    }

    private fun inter(name: String, weight: FontWeight): LoadedFont {
        val path = "font/inter_$name.otf"
        val data = runBlocking { Res.readBytes(path) }
        return LoadedFont(path, { data }, weight, FontStyle.Normal)
    }
}

internal class MotionFrameRaster(private val fixture: MotionFixture) : AutoCloseable {
    private val density = Density(1f, 1f)
    private val measurer = TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr)
    private val scope = CanvasDrawScope()
    private val surface = Surface.makeRasterN32Premul(fixture.width, fixture.height)
    private val canvas = surface.canvas.asComposeCanvas()
    private val pixels = Bitmap().apply { check(allocPixels(fixture.imageInfo)) }

    fun frame(index: Int, count: Int): ByteArray {
        scope.draw(density, LayoutDirection.Ltr, canvas, Size(fixture.width.toFloat(), fixture.height.toFloat())) {
            fixture.draw(this, measurer, index, count)
        }
        check(surface.readPixels(pixels, 0, 0))
        return checkNotNull(pixels.readPixels())
    }

    override fun close() {
        pixels.close()
        surface.close()
    }
}
