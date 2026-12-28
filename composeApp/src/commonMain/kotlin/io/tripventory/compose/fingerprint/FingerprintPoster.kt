package io.tripventory.compose.fingerprint

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFingerprint
import kotlin.math.min

internal enum class FingerprintFormat(val id: String, val width: Int, val height: Int, val label: String) {
    STORY("9x16", 1080, 1920, "9:16"),
    PORTRAIT("4x5", 1080, 1350, "4:5"),
    SQUARE("1x1", 1080, 1080, "1:1"),
    /** Tall phones; the piece sits below the clock. */
    WALLPAPER("wallpaper", 1290, 2796, ""),
}

internal enum class FingerprintDesign(val id: String, val labelKey: String) {
    FINGERPRINT("fingerprint", UiTextFingerprint.MODE_FINGERPRINT),
    SCULPTURE("sculpture", UiTextFingerprint.MODE_SCULPTURE),
    OUTLINES("outlines", UiTextFingerprint.MODE_OUTLINES),
    BOTH("both", UiTextFingerprint.SHARE_BOTH),
    EVOLUTION("evolution", UiTextFingerprint.SHARE_EVOLUTION),
    NEWEST("newest", UiTextFingerprint.SHARE_NEWEST),
    YEAR("year", UiTextFingerprint.SHARE_YEAR),
    EMBLEM("emblem", UiTextFingerprint.SHARE_EMBLEM),
}

internal data class FingerprintPosterSpec(
    val design: FingerprintDesign = FingerprintDesign.FINGERPRINT,
    val format: FingerprintFormat = FingerprintFormat.STORY,
    val material: FingerprintMaterial = FingerprintMaterial.CHAMPAGNE,
    val text: Boolean = true,
    val transparent: Boolean = false,
    /** Only for [FingerprintDesign.YEAR]. */
    val year: Int? = null,
) {
    val fileName: String get() = listOfNotNull("tripventory-fingerprint", design.id, year?.takeIf { design == FingerprintDesign.YEAR }?.toString(),
        format.id, material.id, "transparent".takeIf { transparent }).joinToString("-")
}

/** Designs that say something for this history: one country has no evolution, and an undated history has no year. */
internal fun fingerprintDesigns(piece: TravelFingerprint): List<FingerprintDesign> = FingerprintDesign.entries.filter {
    when (it) {
        FingerprintDesign.EVOLUTION -> piece.size >= 4
        FingerprintDesign.YEAR -> piece.years.isNotEmpty()
        else -> true
    }
}

/** Draws stills and film frames. Everything scales with the canvas, so the preview is the exported picture, only smaller. */
internal class FingerprintPoster(
    private val layout: FingerprintLayout, private val words: FingerprintWords, private val measurer: TextMeasurer, private val family: FontFamily,
) {
    private val renderer = FingerprintRenderer(layout)
    private val reel = FingerprintReel(layout.size)

    fun DrawScope.still(spec: FingerprintPosterSpec, piece: TravelFingerprint) {
        val material = spec.material
        if (!spec.transparent) ground(material)
        val unit = size.width / 1080f
        val area = when {
            spec.format == FingerprintFormat.WALLPAPER -> Rect(0f, size.height * 0.30f, size.width, size.height * 0.82f)
            spec.text -> Rect(0f, size.height * 0.05f, size.width, size.height - captionHeight(unit))
            else -> Rect(0f, 0f, size.width, size.height)
        }
        fun art(pose: FingerprintPose, box: Rect, fill: Float = FINGERPRINT_FILL) = drawIntoCanvas {
            renderer.draw(it, pose, FingerprintViewport(box.center.x, box.center.y, min(box.width, box.height) * fill, unit * 2.4f),
                material, quality = 0.3f, solid = !spec.transparent)
        }
        val total = layout.size
        var title = words.title
        var line = words.summary
        when (spec.design) {
            FingerprintDesign.FINGERPRINT -> art(FingerprintPose.of(FingerprintMode.FINGERPRINT, total), area)
            FingerprintDesign.SCULPTURE -> art(FingerprintPose.of(FingerprintMode.SCULPTURE, total), area)
            FingerprintDesign.OUTLINES -> art(FingerprintPose.of(FingerprintMode.OUTLINES, total), area)
            FingerprintDesign.BOTH -> {
                val wide = area.width > area.height * 0.9f
                val boxes = if (wide) listOf(Rect(area.left, area.top, area.center.x, area.bottom), Rect(area.center.x, area.top, area.right, area.bottom))
                else listOf(Rect(area.left, area.top, area.right, area.center.y), Rect(area.left, area.center.y, area.right, area.bottom))
                art(FingerprintPose.of(FingerprintMode.FINGERPRINT, total), boxes[0])
                art(FingerprintPose.of(FingerprintMode.SCULPTURE, total), boxes[1])
            }
            FingerprintDesign.EVOLUTION -> {
                val gap = 24f * unit
                val labels = if (spec.text) 52f * unit else 0f
                val cell = min((area.width - 3 * gap) / 2, (area.height - 3 * gap) / 2 - labels)
                val left = area.center.x - cell - gap / 2
                val top = area.center.y - cell - labels - gap / 2
                fingerprintStages(total).forEachIndexed { i, count ->
                    val box = Rect(Offset(left + (i % 2) * (cell + gap), top + (i / 2) * (cell + labels + gap)), Size(cell, cell))
                    art(FingerprintPose.of(FingerprintMode.FINGERPRINT, count), box)
                    if (spec.text) label(words.integer(count), box.center.x, box.bottom + 4 * unit, cell, 30f * unit, muted(material), FontWeight.Medium)
                }
            }
            FingerprintDesign.NEWEST -> {
                // The place name is the point of this design; it is the only one that names a country.
                art(FingerprintPose(total.toFloat(), focus = total - 1, focusAmount = 1f), area)
                title = piece.countries.last().name
                line = words.fingerprintSummary(total, piece.continents)
            }
            FingerprintDesign.YEAR -> {
                val at = piece.years.indexOfFirst { it.first == spec.year }.takeIf { it >= 0 } ?: piece.years.lastIndex
                val (year, count) = piece.years[at]
                val before = if (at > 0) piece.years[at - 1].second else piece.undated
                art(FingerprintPose.of(FingerprintMode.FINGERPRINT, count), area)
                title = words.added(year, count - before)
                line = words.fingerprintSummary(count, piece.source.countries.take(count).mapNotNull { it.continent }.distinct().size)
            }
            FingerprintDesign.EMBLEM -> art(FingerprintPose.of(FingerprintMode.FINGERPRINT, total), area, 0.3f)
        }
        if (spec.text && spec.format != FingerprintFormat.WALLPAPER) caption(title, line, unit, material, 1f)
    }

    /** One frame of the loop, without anything that depends on the clock of the device. */
    fun DrawScope.loop(seconds: Float, material: FingerprintMaterial, quality: Float = 0.3f) {
        ground(material)
        val unit = size.width / 1080f
        val pose = reel.pose(seconds)
        drawIntoCanvas {
            renderer.draw(it, pose, FingerprintViewport(size.width / 2, size.height * 0.45f, size.width * 0.43f, unit * 2.4f), material, quality)
        }
        val title = reel.title(seconds)
        if (title > 0.004f) caption(words.title, words.summary, unit, material, title, words.tagline)
        val counter = reel.counter(seconds)
        if (counter > 0.004f) label(words.fingerprintCountries(pose.count.toInt().coerceAtLeast(1)), size.width / 2, size.height * 0.755f,
            size.width * 0.8f, 46f * unit, muted(material).copy(alpha = counter), FontWeight.Medium)
    }

    val seconds: Float get() = reel.seconds
    val posterSecond: Float get() = reel.poster

    private fun DrawScope.captionHeight(unit: Float) = (if (size.height > size.width * 1.5f) 420f else 236f) * unit

    private fun DrawScope.caption(title: String, line: String, unit: Float, material: FingerprintMaterial, strength: Float, tagline: String? = null) {
        val width = size.width * 0.84f
        var y = size.height - captionHeight(unit) + 24f * unit
        y += label(title, size.width / 2, y, width, 62f * unit, ink(material).copy(alpha = strength), FontWeight.Bold) + 14f * unit
        y += label(line, size.width / 2, y, width, 36f * unit, muted(material).copy(alpha = strength), FontWeight.Medium)
        tagline?.let { label(it, size.width / 2, y + 26f * unit, width, 32f * unit, muted(material).copy(alpha = strength * 0.85f), FontWeight.Medium) }
    }

    /** Centred on [x], shrinking long words before it would cut them. Returns the height it took. */
    private fun DrawScope.label(value: String, x: Float, y: Float, width: Float, px: Float, colour: Color, weight: FontWeight): Float {
        var at = px
        while (true) {
            val text = measurer.measure(value, TextStyle(color = colour, fontSize = (at / density / fontScale).sp, fontWeight = weight, fontFamily = family,
                textAlign = TextAlign.Center), TextOverflow.Ellipsis, softWrap = true, maxLines = 1,
                constraints = Constraints(maxWidth = width.toInt().coerceAtLeast(1)))
            if (text.hasVisualOverflow && at > px * 0.55f) { at *= 0.92f; continue }
            drawText(text, topLeft = Offset(x - text.size.width / 2f, y))
            return text.size.height.toFloat()
        }
    }

    private fun DrawScope.ground(material: FingerprintMaterial) {
        if (material === FingerprintMaterial.BLACK_INK) { drawRect(PAPER); return }
        drawRect(Brush.radialGradient(listOf(Color(0xFF1A2130), Color(0xFF0D111B)), Offset(size.width / 2, size.height * 0.42f), size.height * 0.75f))
    }

    private fun ink(material: FingerprintMaterial) = if (material === FingerprintMaterial.BLACK_INK) Color(0xFF16181D) else Color(0xFFF3EEE4)
    private fun muted(material: FingerprintMaterial) = if (material === FingerprintMaterial.BLACK_INK) Color(0xFF5A5C61) else Color(0xFFB9B2A4)

    fun picture(spec: FingerprintPosterSpec, piece: TravelFingerprint): ImageBitmap {
        val image = ImageBitmap(spec.format.width, spec.format.height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(image.width.toFloat(), image.height.toFloat())) { still(spec, piece) }
        return image
    }

    private companion object { val PAPER = Color(0xFFF6F2E9) }
}

/** Four stages, all different, the last one complete. */
internal fun fingerprintStages(total: Int): List<Int> {
    val wanted = listOf(0.12f, 0.35f, 0.65f, 1f).map { (total * it).toInt().coerceIn(1, total) }.toMutableList()
    for (i in wanted.lastIndex - 1 downTo 0) wanted[i] = wanted[i].coerceAtMost(wanted[i + 1] - 1).coerceAtLeast(i + 1)
    return wanted
}

/** Localized words of a picture. Plain values, so an exporter thread can use them. */
internal class FingerprintWords(private val strings: UiStrings, countries: Int, continents: Int) {
    val title = strings.text(UiTextFingerprint.TITLE)
    val tagline = strings.text(UiTextFingerprint.TAGLINE)
    val summary = strings.fingerprintSummary(countries, continents)
    fun integer(value: Int) = strings.integer(value.toLong())
    fun fingerprintCountries(count: Int) = strings.fingerprintCountries(count)
    fun fingerprintSummary(countries: Int, continents: Int) = strings.fingerprintSummary(countries, continents)
    fun added(year: Int, count: Int) = strings.text(UiTextFingerprint.SHARE_YEAR_ADDED, year, strings.fingerprintCountries(count))
}

/** The fingerprint as line art: one path for each country, in order of discovery, for engraving and print. */
internal object FingerprintVector {
    fun svg(layout: FingerprintLayout, title: String, material: FingerprintMaterial): String = buildString {
        val frame = layout.frame(layout.size.toFloat())
        val half = 1000f
        val scale = half * 0.95f / frame.extent
        fun x(v: Int, layer: FingerprintLayer) = half + (blend(layout.art[2 * v], layout.shape[2 * v], layer, frame) - frame.centreX) * scale
        fun y(v: Int, layer: FingerprintLayer) = half + (blend(layout.art[2 * v + 1], layout.shape[2 * v + 1], layer, frame) - frame.centreY) * scale
        val stroke = (half * 2 / (layout.size + 3) * 0.24f).coerceIn(1.2f, 9f)
        val colour = material.rgb(if (material.gloss > 0f) 0.62f else 1f).toString(16).padStart(6, '0')
        append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 2000 2000\"><title>").append(escape(title)).append("</title>")
        append("<g fill=\"none\" stroke=\"#").append(colour).append("\" stroke-width=\"").append(short(stroke))
            .append("\" stroke-linejoin=\"round\" stroke-linecap=\"round\">")
        layout.layers.forEachIndexed { index, layer ->
            append("<path id=\"country-").append(index + 1).append("\" d=\"")
            val open = frame.openness > 0.5f
            for (contour in layer.contours) {
                if (!contour.inArtwork && !open) continue
                val hiddenBit = if (open) 2 else 1
                fun shown(v: Int) = layout.hidden[v].toInt() and hiddenBit == 0
                var pen = false
                var closed = true
                for (v in contour.first until contour.last) {
                    if (!shown(v)) { pen = false; closed = false; continue }
                    append(if (pen) 'L' else 'M').append(short(x(v, layer))).append(' ').append(short(y(v, layer)))
                    pen = true
                }
                if (closed) append('Z')
                else if (pen && shown(contour.first)) append('L').append(short(x(contour.first, layer))).append(' ').append(short(y(contour.first, layer)))
            }
            append("\"/>")
        }
        append("</g></svg>")
    }

    /** The pile of unchanged outlines: one path without a fill for each country. */
    fun outlines(layout: FingerprintLayout, title: String, material: FingerprintMaterial): String = buildString {
        val pile = FingerprintPile(layout)
        val extent = pile.extent(layout.size.toFloat())
        append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 2000 2000\"><title>").append(escape(title)).append("</title>")
        append("<g fill=\"none\" stroke-linejoin=\"round\" stroke=\"#").append(material.rgb(if (material.gloss > 0f) 0.62f else 1f).toString(16).padStart(6, '0'))
            .append("\" stroke-width=\"").append(short((90f / (layout.size + 10)).coerceIn(1.2f, 6f))).append("\">")
        layout.layers.forEachIndexed { index, layer ->
            val o = layer.outline
            val scale = pile.scale(index, extent) * 950f
            append("<path id=\"country-").append(index + 1).append("\" d=\"")
            o.rings.forEachIndexed { which, r ->
                var pen = false
                for (k in 0..r.size / 2) {
                    val v = k % (r.size / 2)
                    append(if (pen) 'L' else 'M').append(short(1000f + (r[2 * v] - o.middleX) * scale)).append(' ').append(short(1000f + (r[2 * v + 1] - o.middleY) * scale))
                    // An edge that only the map makes is not a coast.
                    pen = !o.seams[which][v]
                }
            }
            append("\"/>")
        }
        append("</g></svg>")
    }

    private fun blend(art: Float, shape: Float, layer: FingerprintLayer, frame: FingerprintFrame) =
        art + (shape * layer.radius * FingerprintLayout.OPEN_SCALE - art) * frame.openness

    private fun short(value: Float): String {
        val tenths = kotlin.math.round(value * 10).toInt()
        return if (tenths % 10 == 0) "${tenths / 10}" else "${if (tenths < 0) "-" else ""}${kotlin.math.abs(tenths) / 10}.${kotlin.math.abs(tenths) % 10}"
    }

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
