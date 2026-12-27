package io.tripventory.compose.records

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.shared.marginalia.MarginFact
import io.tripventory.shared.marginalia.MarginGroup
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class MarginaliaResponsiveLayoutTest {
    @BeforeTest fun registerDrawingBackend() = registerSkikoComposeImplementation()
    @AfterTest fun clearDrawingBackend() = clearSkikoComposeImplementation()

    private val strings = UiStrings(UiLanguages.fromTag("de"))
    private val notes = listOf(
        MarginNoteUi(MarginFact("CLOCK_SHIFT", MarginGroup.TIME, emptyMap(), listOf(MarginEvidence(EvidenceKind.FLIGHT, "flight"))),
            "12,0 h", "Du hast deine Uhr um 12 Stunden verstellt, Flug für Flug.",
            listOf("Berechnet aus zwei Flügen mit bekannten Zeiten.")),
        MarginNoteUi(MarginFact("EARTH_LAPS", MarginGroup.DISTANCE, emptyMap(), listOf(MarginEvidence(EvidenceKind.FLIGHT, "flight"))),
            "0,5×", "Du bist 20.557 km geflogen: ein halber Erdumfang.", emptyList()),
    )

    @Test fun desktopNotesShareOneRowAndDoubleTextOnPhoneStacksThem() {
        for ((width, fontScale) in listOf(1000 to 1f, 360 to 2f, 1000 to 2f)) {
            val height = 844
            val density = Density(1f, fontScale)
            val scene = ImageComposeScene(width = width, height = height, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Box(Modifier.fillMaxWidth().padding(16.dp)) {
                            MarginNotePair(notes, strings, { _, _ -> }, {})
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.nodes()
                val first = nodes.tag("marginalia-note-CLOCK_SHIFT").boundsInRoot
                val second = nodes.tag("marginalia-note-EARTH_LAPS").boundsInRoot
                if (fontScale == 1f) {
                    assertTrue(abs(first.top - second.top) <= 1f && first.right + 7f <= second.left)
                    assertTrue(abs(first.width - second.width) <= 1f && abs(first.height - second.height) <= 1f)
                } else {
                    assertTrue(first.bottom + 7f <= second.top && abs(first.width - second.width) <= 1f)
                }
                for (id in listOf("CLOCK_SHIFT", "EARTH_LAPS")) {
                    nodes.tag("marginalia-evidence-$id").assertTouchFits(width, height)
                    nodes.tag("marginalia-share-$id").assertTouchFits(width, height)
                }
                nodes.assertTextFits(width, fontScale)
            } finally { scene.close() }
        }
    }

    @Test fun shareSaveAndCloseAreDistinctUsableTargetsAtNormalAndDoubleText() {
        for ((width, fontScale) in listOf(480 to 1f, 360 to 2f)) {
            val density = Density(1f, fontScale)
            val actions = mutableListOf<String>()
            val scene = ImageComposeScene(width = width, height = 400, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Box(Modifier.fillMaxWidth().padding(20.dp)) {
                            MarginaliaExportControls(strings, true, { actions += "share" }, { actions += "save" }) { actions += "close" }
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.nodes()
                val share = nodes.tag("marginalia-export-share")
                val save = nodes.tag("marginalia-export-save")
                val close = nodes.tag("marginalia-close")
                assertTrue(abs(share.boundsInRoot.width - save.boundsInRoot.width) <= 1f)
                if (fontScale == 1f) {
                    assertTrue(abs(share.boundsInRoot.top - save.boundsInRoot.top) <= 1f &&
                        abs(share.boundsInRoot.height - save.boundsInRoot.height) <= 1f &&
                        share.boundsInRoot.right + 7f <= save.boundsInRoot.left)
                } else assertTrue(share.boundsInRoot.bottom + 7f <= save.boundsInRoot.top)
                for (node in listOf(share, save, close)) {
                    node.assertTouchFits(width, 400)
                    scene.sendPointerEvent(PointerEventType.Press, node.boundsInRoot.center, type = PointerType.Touch)
                    scene.sendPointerEvent(PointerEventType.Release, node.boundsInRoot.center, type = PointerType.Touch)
                }
                scene.render(64_000_000L).close()
                assertEquals(listOf("share", "save", "close"), actions)
                nodes.assertTextFits(width, fontScale)
            } finally { scene.close() }
        }
    }

    @Test fun genuineHorizontalAndVerticalTextClippingNeverPassesTheGeometryCheck() {
        val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f, 1f), LayoutDirection.Ltr)
        val horizontal = measurer.measure(AnnotatedString("Teilen"), TextStyle(fontSize = 32.sp),
            softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = 12, maxHeight = 160))
        assertTrue(horizontal.hasVisualOverflow)
        assertFalse(horizontal.renderedTextFits(), "A real horizontal crop must fail")
        val vertical = measurer.measure(AnnotatedString("Teilen\nSpeichern"), TextStyle(fontSize = 32.sp),
            maxLines = 1, constraints = Constraints(maxWidth = 300, maxHeight = 160))
        assertTrue(vertical.hasVisualOverflow)
        assertFalse(vertical.renderedTextFits(), "A missing line must fail")

        // A complete layout is drawn on a padded surface without clipping.
        // Deliberately test the same actual glyphs against a cropped viewport,
        // so an implementation which accidentally clips before inspecting
        // pixels cannot pass this negative control.
        val full = measurer.measure(AnnotatedString("Teilen"), TextStyle(fontSize = 32.sp),
            constraints = Constraints(maxWidth = 300, maxHeight = 160))
        // An arbitrary default 32sp font may have genuine ink overhang outside
        // its natural layout size. Give this positive control an intentional
        // interior origin, unlike the zero-inset production geometry checks.
        val inset = 16
        val padded = IntSize(full.size.width + 2 * inset, full.size.height + 2 * inset)
        assertTrue(full.inkFits(padded, paintInset = inset), "The complete inset glyph raster must fit: ${full.size}")
        assertFalse(full.inkFits(IntSize(padded.width, inset + full.size.height / 2), paintInset = inset),
            "A partially cropped glyph height must fail")
        assertFalse(full.inkFits(IntSize(inset + full.size.width / 2, padded.height), paintInset = inset),
            "A partially cropped glyph width must fail")
    }

    private fun ImageComposeScene.nodes() = semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
    private fun List<SemanticsNode>.tag(name: String) = single { it.config.getOrNull(SemanticsProperties.TestTag) == name }
    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
    private fun SemanticsNode.assertTouchFits(width: Int, height: Int) {
        val bounds = touchBoundsInRoot
        assertTrue(bounds.width >= 44f && bounds.height >= 44f && bounds.left >= 0f && bounds.top >= 0f &&
            bounds.right <= width.toFloat() && bounds.bottom <= height.toFloat(), "Clipped touch target: $bounds")
    }
    private fun List<SemanticsNode>.assertTextFits(width: Int, fontScale: Float) {
        val layouts = mutableListOf<TextLayoutResult>()
        forEach { node -> node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts); Unit }
        assertTrue(layouts.isNotEmpty())
        layouts.forEach {
            assertTrue(it.renderedTextFits(),
                "Clipped at width=$width fontScale=$fontScale: ${it.layoutInput.text}; actual=${it.size}, " +
                    "paragraph=${it.multiParagraph.width}×${it.multiParagraph.height}, " +
                    "constraints=${it.layoutInput.constraints}, widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, " +
                    "lines=${(0 until it.lineCount).map { line -> listOf(it.getLineLeft(line), it.getLineTop(line), it.getLineRight(line), it.getLineBottom(line)) }}")
        }
    }

    // Skiko's width-overflow flag compares a paragraph allocation (which can be
    // wider than its intrinsic text) to the measured node. Line top/bottom and
    // character boxes are typographic cells, not the actual glyph ink; e.g.
    // a 20px single line may report top -1 with all painted pixels inside.
    private fun TextLayoutResult.renderedTextFits(): Boolean {
        val value = layoutInput.text.text
        if (didOverflowHeight || lineCount == 0 || getLineEnd(lineCount - 1) != value.length) return false
        if ((0 until lineCount).any { line ->
                isLineEllipsized(line) || getLineLeft(line) < 0f || getLineRight(line) > size.width
            }) return false
        if (!value.indices.filterNot { value[it].isWhitespace() }.all { offset ->
                val box = getBoundingBox(offset)
                box.left >= 0f && box.right <= size.width
            }) return false
        return inkFits(size)
    }

    /** Paint the same laid-out paragraph, with no TextPainter/node clipping, into a padded Skia bitmap. */
    private fun TextLayoutResult.inkFits(viewport: IntSize, paintInset: Int = 0): Boolean {
        if (layoutInput.text.text.all(Char::isWhitespace)) return true
        // The pad is for inspecting overflow, not a permitted spill tolerance.
        val pad = 64
        val width = maxOf(size.width + paintInset, viewport.width, ceil(multiParagraph.width).toInt() + paintInset) + 2 * pad
        val height = maxOf(size.height + paintInset, viewport.height, ceil(multiParagraph.height).toInt() + paintInset) + 2 * pad
        val bitmap = ImageBitmap(width, height)
        val canvas = Canvas(bitmap)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(width.toFloat(), height.toFloat())) {
            drawRect(Color.Transparent, blendMode = BlendMode.Src)
        }
        canvas.save()
        try {
            canvas.translate((pad + paintInset).toFloat(), (pad + paintInset).toFloat())
            multiParagraph.paint(canvas, color = Color.White)
        } finally { canvas.restore() }
        val pixels = bitmap.toPixelMap()
        var hasInk = false
        for (y in 0 until height) for (x in 0 until width) {
            if (pixels[x, y].alpha == 0f) continue
            hasInk = true
            if (x < pad || x >= pad + viewport.width || y < pad || y >= pad + viewport.height) return false
        }
        // Blank rendering must not accidentally certify a nonblank string.
        return hasInk
    }
}
