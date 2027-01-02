package io.tripventory.compose.aircraft

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.AirlineArtworkMark
import io.tripventory.compose.AirlineMarkFormat
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tan

/** Outlines of the letters that titles need. They are small, never change and look the same on every platform. */
internal class AircraftGlyphs(raw: String) {
    private class Glyph(val advance: Int, val path: String)
    private class Font(val capital: Int, val glyphs: HashMap<Char, Glyph> = HashMap())

    private val fonts = HashMap<String, Font>()

    init {
        for (line in raw.lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val f = line.split('\t')
            if (f[1].isEmpty()) fonts[f[0]] = Font(f[2].toInt()) else fonts.getValue(f[0]).glyphs[f[1][0]] = Glyph(f[2].toInt(), f.getOrElse(3) { "" })
        }
    }

    fun covers(font: String, text: String) = fonts[font.substringBefore('*')]?.glyphs?.keys?.containsAll(text.toList()) == true

    /** A word as pixels, together with its size in capital heights: width, and the share of the picture above the middle of the capitals. */
    class Word(val decal: AircraftDecal, val width: Float, val height: Float)

    fun word(text: String, font: String, slant: Float, spacing: Float): Word {
        val face = fonts.getValue(font.substringBefore('*'))
        val wide = font.substringAfter('*', "1").toFloat()
        val scale = CAPITAL / face.capital.toFloat()
        // Room for accents above and for letters that reach below the line; the capitals stand exactly in the middle.
        val height = (CAPITAL * 1.72f).roundToInt()
        val baseline = height / 2f + CAPITAL / 2f
        var advance = 0f
        for (c in text) advance += face.glyphs[c]?.let { it.advance + spacing * face.capital } ?: (face.capital * 0.4f)
        val lean = slant * CAPITAL
        val width = ceil(advance * scale * wide + lean + 4).toInt().coerceAtLeast(1)
        val image = ImageBitmap(width, height)
        val canvas = Canvas(image)
        val paint = Paint().apply { color = Color.White; isAntiAlias = true }
        var x = 2f
        for (c in text) {
            val glyph = face.glyphs[c]
            if (glyph != null && glyph.path.isNotEmpty()) {
                canvas.save()
                canvas.translate(x, baseline)
                if (slant != 0f) canvas.skew(-slant, 0f)
                canvas.scale(scale * wide, scale)
                canvas.drawPath(PathParser().parsePathString(glyph.path).toPath(), paint)
                canvas.restore()
            }
            x += (glyph?.let { it.advance + spacing * face.capital } ?: (face.capital * 0.4f)) * scale * wide
        }
        return Word(decal(image, stencil = true), width / CAPITAL.toFloat(), height / CAPITAL.toFloat())
    }

    private companion object { const val CAPITAL = 56 }
}

/** Bundled airline marks as pixels. The files are those of the airline badges; nothing is stored twice. */
internal object AircraftMarks {
    private const val LARGE = 288

    fun vector(raw: String): AircraftDecal {
        val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
        val (width, height, x, y) = lines[1].split('\t').map(String::toFloat)
        val scale = LARGE / max(width, height)
        val image = ImageBitmap(max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()))
        val canvas = Canvas(image)
        canvas.scale(scale, scale)
        canvas.translate(-x, -y)
        val paint = Paint().apply { isAntiAlias = true }
        for (line in lines.drop(3)) {
            val (fill, rule, data) = line.split('\t')
            paint.color = Color(0xff000000L or fill.drop(1).toLong(16))
            val path: Path = PathParser().parsePathString(data).toPath()
            path.fillType = if (rule == "evenodd") PathFillType.EvenOdd else PathFillType.NonZero
            canvas.drawPath(path, paint)
        }
        return decal(image)
    }

    /** The ink of a raster mark, without its empty border and never larger than needed. */
    fun raster(image: ImageBitmap, mark: AirlineArtworkMark): AircraftDecal {
        // Large marks are cropped when they are imported. Small ones keep the border that `airline-artwork.tsv` measures.
        val ink = mark.ink.takeIf { mark.format == AirlineMarkFormat.B && it.left + it.width <= image.width && it.top + it.height <= image.height }
        val from = if (ink == null) IntOffset.Zero else IntOffset(ink.left, ink.top)
        val size = if (ink == null) IntSize(image.width, image.height) else IntSize(ink.width, ink.height)
        val scale = minOf(1f, LARGE / max(size.width, size.height).toFloat())
        val small = ImageBitmap(max(1, (size.width * scale).roundToInt()), max(1, (size.height * scale).roundToInt()))
        Canvas(small).drawImageRect(image, from, size, IntOffset.Zero, IntSize(small.width, small.height), Paint().apply { filterQuality = FilterQuality.High })
        return decal(small)
    }
}

private fun decal(image: ImageBitmap, stencil: Boolean = false) = AircraftDecal(image.width, image.height, image.toPixelMap().buffer, stencil)

/** Fits the words and marks of a livery onto an airframe. */
internal object AircraftDecalPlacer {
    private fun edge(a: AircraftAirframe, height: Float) = a.finRootY + tan(a.finSweep * PI.toFloat() / 180) * height + a.finRoot + (a.finTip - a.finRoot) * (height / a.finHeight).coerceIn(0f, 1f)

    fun place(appearance: AircraftAppearance, mesh: AircraftMesh, glyphs: AircraftGlyphs, mark: AircraftDecal?, word: (LiveryTitle) -> AircraftGlyphs.Word): AircraftPaint {
        val a = mesh.airframe
        val livery = appearance.livery
        val body = ArrayList<PlacedDecal>()
        val fin = ArrayList<PlacedDecal>()
        // An engine below the fin hides its foot, so everything on the fin moves up.
        val hidden = a.engines.firstOrNull { it.mount == AircraftMount.FIN && it.blades == 0 }?.let { (it.diameter * (1f + it.drop) / a.finHeight).coerceAtMost(0.45f) } ?: 0f
        val finY = AircraftPaint.finMiddle(a)
        // A mark inside of a painted disc stays exactly where the disc is.
        val free = livery.layers.none { it.frame == LiveryFrame.FIN && it.shape == LiveryShape.DISC }
        fun onFin(decal: AircraftDecal, x: Float, y: Float, halfWidth: Float, halfHeight: Float, ink: Int?, plate: Int?, turn: Float = 0f, mark: LiveryMark? = null) {
            val room = 1 - hidden
            var centre = finY + (x + (hidden + y * room - y) * 0.6f) * a.finHeight
            val height = (hidden + y * room) * a.finHeight
            var scale = room
            if (free && turn == 0f) {
                // The fin is narrow and leans back: whatever would run over its edges becomes smaller and moves inside.
                val corner = if (halfWidth < halfHeight * 1.5f) 0.6f else 1f
                fun lead() = a.finRootY + tan(a.finSweep * PI.toFloat() / 180) * (height + halfHeight * scale * corner)
                fun trail() = minOf(edge(a, height - halfHeight * scale * corner), edge(a, height + halfHeight * scale * corner))
                while (2 * halfWidth * scale > (trail() - lead()) * 0.92f && scale > 0.45f) scale *= 0.96f
                centre = centre.coerceIn(lead() + halfWidth * scale, maxOf(lead() + halfWidth * scale, trail() - halfWidth * scale))
            }
            fin += PlacedDecal(decal, centre, mesh.finRootZ + height, halfWidth * scale, halfHeight * scale, ink, plate, turn = turn, fade = mark?.fade, facing = mark?.facing ?: 0)
        }
        // A place along the body is a share of its length, or metres from the nose above 1: large letters keep their distance to the first door in every length of a family.
        fun along(x: Float) = if (x > 1f) x else x * a.length
        // A small mark is painted next to the first door, never across it, and pushes the title behind it.
        var pushed = 0f
        fun behindDoor(m: LiveryMark, halfWidth: Float): Float {
            val x = along(m.x)
            val door = a.doors[0] * a.length
            return if (m.size < 0.35f && a.doors[0] < 0.25f && x > door) max(x, door + halfWidth + 0.6f).also { pushed = it - x } else x
        }
        val cowl = ArrayList<PlacedDecal>()
        val tip = ArrayList<PlacedDecal>()
        // Only a device that stands up is wide enough to carry something.
        val upright = a.tip == AircraftTip.SHARKLET || a.tip == AircraftTip.BLENDED || a.tip == AircraftTip.SPLIT || a.tip == AircraftTip.FEATHER || a.tip == AircraftTip.CANTED
        val nacelle = a.engines.firstOrNull()?.takeIf { it.blades == 0 && (it.mount == AircraftMount.WING || it.mount == AircraftMount.REAR) }
        for (m in livery.marks) {
            if (mark == null) continue
            if (m.on == LiveryFrame.TIP) {
                val halfHeight = m.size * a.tipSize / 2
                if (upright) tip += PlacedDecal(mark, m.x * a.tipSize, m.y * a.tipSize, halfHeight * mark.width / mark.height, halfHeight, m.ink, null, facing = m.facing)
                continue
            }
            val unit = if (m.onFin) a.finHeight else a.height
            val halfHeight = m.size * unit / 2
            val halfWidth = halfHeight * mark.width / mark.height
            if (m.onFin) onFin(mark, m.x, m.y, halfWidth, halfHeight, m.ink, m.plate, mark = m)
            else body += PlacedDecal(mark, behindDoor(m, halfWidth), AircraftPaint.arc(a, m.y), halfWidth, halfHeight, m.ink, m.plate, fade = m.fade, facing = m.facing)
        }
        var next = (a.doors[0].takeIf { it < 0.25f } ?: 0.08f) * a.length + 0.9f
        class Line(val word: AircraftGlyphs.Word, val y: Float, val halfWidth: Float, val halfHeight: Float, val title: LiveryTitle)
        val lines = ArrayList<Line>()
        for (t in livery.titles) {
            if (!glyphs.covers(t.font, t.text)) continue
            val word = word(t)
            if (t.on == LiveryFrame.ENGINE || t.on == LiveryFrame.TIP) {
                val capital = t.size * (if (t.on == LiveryFrame.TIP) a.tipSize else nacelle?.diameter ?: 0f)
                val halfWidth = word.width * capital / 2; val halfHeight = word.height * capital / 2
                if (t.on == LiveryFrame.TIP) { if (upright) tip += PlacedDecal(word.decal, t.x * a.tipSize, t.y * a.tipSize, halfWidth, halfHeight, t.color, null, turn = t.turn) }
                else if (nacelle != null) cowl += PlacedDecal(word.decal, t.x * nacelle.length, t.y * nacelle.diameter / 2, halfWidth, halfHeight, t.color, null)
                continue
            }
            val unit = if (t.onFin) a.finHeight else a.height
            var capital = t.size * unit
            // A long title never runs into the cockpit and never past the middle of a short body.
            if (!t.onFin) capital *= minOf(1f, a.length * 0.46f / (word.width * capital))
            val halfWidth = word.width * capital / 2; val halfHeight = word.height * capital / 2
            if (t.onFin) onFin(word.decal, t.x, t.y, halfWidth, halfHeight, t.color, null, t.turn)
            else {
                val y = if (t.stays) along(t.x) + pushed else max(along(t.x), next + halfWidth)
                next = y + halfWidth + 0.02f * a.length
                lines += Line(word, y, halfWidth, halfHeight, t)
            }
        }
        val from = lines.minOfOrNull { it.y - it.halfWidth } ?: 0f; val to = lines.maxOfOrNull { it.y + it.halfWidth } ?: 0f
        for (l in lines) body += PlacedDecal(l.word.decal, l.y, AircraftPaint.arc(a, l.title.y), l.halfWidth, l.halfHeight, l.title.color, null, rightY = if (l.title.stays) l.y else from + to - l.y)
        val registration = appearance.registration
        if (registration != null && registration.length in 3..8 && mesh.detail >= 2 && glyphs.covers("medium", registration)) {
            val title = LiveryTitle(LiveryFrame.BODY, registration, "medium", if (ProceduralLiveryGenerator.luminance(livery.base) > 0.25f) 0x2A303A else 0xF4F5F7, 0.72f, -0.18f, 0.085f, 0f, 0.05f)
            val word = word(title)
            val capital = title.size * a.height
            body += PlacedDecal(word.decal, title.x * a.length, AircraftPaint.arc(a, title.y), word.width * capital / 2, word.height * capital / 2, title.color, null)
        }
        return AircraftPaint(mesh, livery, body, fin, cowl, tip)
    }
}
