package io.tripventory.compose.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.icons.CountrySealEmblem
import io.tripventory.compose.icons.CountrySealTileState
import io.tripventory.compose.icons.parseCountrySealsTsv
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import org.jetbrains.skia.EncodedImageFormat
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.math.abs

/** Render actual bundled seal artwork and actual localized tile UI, not a synthetic graphic. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class CountrySealLayoutJvmTest {
    @BeforeTest
    fun initSkiko() { registerSkikoComposeImplementation() }

    @AfterTest
    fun cleanupSkiko() { clearSkikoComposeImplementation() }

    private fun catalogueText() =
        requireNotNull(readBundledResourceBytesSyncOrNull("files/seals/country-seals.tsv")).decodeToString()

    private fun catalog() = parseCountrySealsTsv(catalogueText()).also { assertEquals(81, it.size) }

    @Test
    fun everyPublishedSealHasCrispActualArtworkAt32Dp() {
        val source = catalogueText()
        val artwork = parseCountrySealsTsv(source).values.toList()
        assertEquals(81, artwork.size)
        val pigments = source.lineSequence().filter { it.isNotBlank() && !it.startsWith('#') }.associate { line ->
            val (slug, _, _, layers) = line.split('\t', limit = 4)
            slug to layers.split('|').map { layer ->
                (0xFF000000L or layer.substringBefore(':').toLong(16)).toInt()
            }.toSet()
        }
        assertEquals(artwork.map { it.slug }.toSet(), pigments.keys)
        val density = Density(1f, fontScale = 2f)
        val scene = ImageComposeScene(width = 288, height = 320, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density) {
                    Column {
                        artwork.chunked(9).forEach { row ->
                            Row {
                                row.forEach { emblem ->
                                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                        CountrySealEmblem(emblem, CountrySealTileState.COMPLETED, size = 32.dp)
                                    }
                                }
                            }
                        }
                        // Same-render background control, without an image or rounded clip.
                        Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            val image = scene.render(32_000_000L).use { frame ->
                requireNotNull(frame.encodeToData(EncodedImageFormat.PNG)).use { data ->
                    ImageIO.read(data.bytes.inputStream())
                }
            }
            val background = image.getRGB(16, 9 * 32 + 16)
            artwork.forEachIndexed { index, emblem ->
                val x0 = (index % 9) * 32
                val y0 = (index / 9) * 32
                val count = declaredPigmentPixels(image, x0, y0, pigments.getValue(emblem.slug), background)
                assertTrue(count >= 8, "Missing declared pigment in central 32dp emblem: ${emblem.slug} ($count pixels)")
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun centralPigmentWitnessRejectsRoundedEdgeNoiseAndAcceptsMonochromeArt() {
        val background = 0xff293343.toInt()
        val pigment = 0xff87dcd2.toInt()
        val image = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 32) for (x in 0 until 32) image.setRGB(x, y, background)
        // Even exact palette colors on an edge (plus anti-aliased variants) cannot
        // masquerade as real central art.
        for (i in 0 until 32) {
            image.setRGB(i, 2, pigment)
            image.setRGB(i, 3, 0xff5d8b8b.toInt())
        }
        assertEquals(0, declaredPigmentPixels(image, 0, 0, setOf(pigment), background))
        // A legitimate one-pigment design is enough; do not demand multiple colors.
        for (y in 10 until 12) for (x in 8 until 12) image.setRGB(x, y, pigment)
        assertEquals(8, declaredPigmentPixels(image, 0, 0, setOf(pigment), background))
        assertEquals(0, declaredPigmentPixels(image, 0, 0, setOf(background), background))
    }

    private fun declaredPigmentPixels(
        image: BufferedImage, x0: Int, y0: Int, pigments: Set<Int>, background: Int,
    ): Int {
        var count = 0
        // The 32x25.6dp emblem is vertically centered in the 32dp cell. This
        // rectangle is well within its rounded shape, away from all edge AA.
        for (y in y0 + 10 until y0 + 22) {
            for (x in x0 + 8 until x0 + 24) {
                val pixel = image.getRGB(x, y)
                if (pixel != background && pixel in pigments) count++
            }
        }
        return count
    }

    @Test
    fun all81TitlesAndProgressRemainReadableAt200PercentInAllSevenLocales() {
        val artwork = catalog()
        val density = Density(1f, fontScale = 2f)
        val columns = countrySealColumns(maxWidthDp = 320f, fontScale = 2f)
        assertEquals(3, columns)
        for (locale in listOf("en", "pl", "de", "es", "fr", "it", "pt")) {
            val strings = UiStrings(UiLanguages.fromTag(locale))
            val translations = strings.ownTranslations()
            val items = artwork.values.map { emblem ->
                val code = "$COUNTRY_SEAL_CODE_PREFIX${emblem.slug.uppercase()}"
                val key = "set.$code.name"
                val title = requireNotNull(translations[key]) { "Missing $locale $key" }
                // Synthetic maximum-current-size progress used only to stress the actual title and count layout.
                CountrySealTileItem(emblem.slug, code, emblem.slug, title, 83, 84, emblem.region, emblem.scope, emblem)
            }
            assertTrue(translations.getValue("country_seal.detail.tp_on_completion").contains("{0}"))
            assertTrue(translations.getValue("country_seal.detail.tp_on_completion") != translations.getValue("country_seal.detail.tp_bonus"))
            val scene = ImageComposeScene(width = 360, height = 7200, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides strings, LocalDensity provides density) {
                        Column(Modifier.fillMaxWidth().padding(20.dp)) {
                            SealGrid(items, columns, onSelect = { error("Layout must not select a seal") })
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val tiles = items.map { item ->
                    val tile = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "country-seal-tile-${item.slug}" }
                    val bounds = tile.boundsInRoot
                    assertTrue(bounds.left >= 0f && bounds.right <= 360f && bounds.top >= 0f && bounds.bottom <= 7200f &&
                        bounds.width >= 48f && bounds.height >= 48f, "$locale ${item.slug} tile is clipped: $bounds")
                    val children = tile.subtree().toList()
                    for (text in listOf(item.title, "83/84")) {
                        val label = children.single { it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == text } == true }
                        val layouts = mutableListOf<TextLayoutResult>()
                        assertTrue(label.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                        val layout = layouts.single()
                        assertEquals(layout.layoutInput.constraints.maxWidth, layout.size.width,
                            "$locale ${item.slug} $text must occupy the measured column at 200%")
                        assertTrue(!layout.hasVisualOverflow,
                            "$locale ${item.slug} $text is clipped at 200%: width=${layout.didOverflowWidth}, " +
                                "height=${layout.didOverflowHeight}, size=${layout.size}, " +
                                "constraints=${layout.layoutInput.constraints}, lines=${layout.lineCount}")
                        assertTrue(label.boundsInRoot.top >= bounds.top && label.boundsInRoot.bottom <= bounds.bottom &&
                            label.boundsInRoot.left >= bounds.left && label.boundsInRoot.right <= bounds.right)
                    }
                    bounds
                }
                tiles.chunked(columns).forEach { row ->
                    assertTrue(row.all { abs(it.top - row.first().top) <= 1f && abs(it.height - row.first().height) <= 1f },
                        "$locale row card heights are not aligned: $row")
                }
            } finally {
                scene.close()
            }
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}
