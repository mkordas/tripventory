package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toAwtImage
import io.tripventory.compose.map.WorldMapData
import java.io.File
import javax.imageio.ImageIO

@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
internal object FingerprintLab {
    val byKey by lazy { WorldMapData.rings.groupBy { it.countryKey } }
    fun outlines(keys: List<String>) = keys.map { FingerprintGeometry.outline(it, byKey[it].orEmpty()) }
    fun sheet(name: String, cols: Int, w: Int, cells: List<(Canvas, FingerprintViewport) -> Unit>) {
        val rows = (cells.size + cols - 1) / cols
        val image = ImageBitmap(w * cols, w * rows); val c = Canvas(image)
        c.drawRect(0f, 0f, w * cols.toFloat(), w * rows.toFloat(), Paint().apply { color = Color(0xFF101522) })
        cells.forEachIndexed { i, d -> d(c, FingerprintViewport(i % cols * w + w / 2f, i / cols * w + w / 2f, w * .45f)) }
        ImageIO.write(image.toAwtImage(), "png", File(System.getenv("FP_OUT"), "$name.png").apply { parentFile.mkdirs() })
    }
    @JvmStatic fun main(args: Array<String>) {
        androidx.compose.ui.platform.registerSkikoComposeImplementation()
        when (args.firstOrNull() ?: "modes") {
            "modes" -> {
                val r = listOf(12, 35, 133).map { FingerprintRenderer(FingerprintLayout.of(outlines(FingerprintFixtures.world(it)))) }
                sheet("modes", 3, 620, r.flatMap { x -> listOf(.47f, .94f, 1.2f).map { t -> { c: Canvas, v: FingerprintViewport -> x.draw(c, FingerprintPose(x.layout.size.toFloat(), t, .42f * t), v) } } })
            }
            "focus" -> {
                val x = FingerprintRenderer(FingerprintLayout.of(outlines(FingerprintFixtures.world(60))))
                fun p(k: Float, m: FingerprintMode, f: Int) = FingerprintPose.of(m, 60).copy(focus = f, focusAmount = k)
                sheet("focus", 4, 520, FingerprintMode.entries.flatMap { m -> listOf(.33f to 12, .66f to 12, 1f to 12, 1f to 37).map { (k, f) -> { c: Canvas, v: FingerprintViewport -> x.draw(c, p(k, m, f), v) } } })
            }
            "countries" -> {
                byKey.forEach { (k, r) -> val o = FingerprintGeometry.outline(k, r); if (o.rings.size != r.size || o.approximate) println("$k ${r.size} -> ${o.rings.size} ${o.approximate}") }
                val keys = "RUS CAN GRL CHL NOR JPN IDN PHL NZL FJI KIR MDV SYC SGP MCO MLT VAT GBR FRA ITA ISL GRC MDG AUS LKA CUB ARG ZAF IND THA HRV USA PRT ESP NLD ATA".split(" ")
                sheet("countries", 9, 270, keys.map { k -> val x = FingerprintRenderer(FingerprintLayout.of(outlines(listOf(k)))); { c: Canvas, v: FingerprintViewport -> x.draw(c, FingerprintPose(1f), v) } })
            }
            "celebrate" -> {
                val x = FingerprintRenderer(FingerprintLayout.of(outlines(FingerprintFixtures.world(41))))
                sheet("celebrate", 5, 420, listOf(.5f, 1f, 1.5f, 2f, 2.4f, 2.8f, 3.1f, 3.5f, 4f, 4.6f).map { t -> { c: Canvas, v: FingerprintViewport -> x.draw(c, FingerprintCelebration.pose(t, 40, 41, FingerprintPose.of(FingerprintMode.FINGERPRINT, 41)), v) } })
            }
            "reel" -> {
                val x = FingerprintRenderer(FingerprintLayout.of(outlines(FingerprintFixtures.world(args[1].toInt()))))
                val r = FingerprintReel(x.layout.size)
                sheet("reel", 6, 360, (0 until 18).map { i -> { c: Canvas, v: FingerprintViewport -> x.draw(c, r.pose(r.seconds * i / 17f * .9999f), v) } })
            }
            "stray" -> {
                val l = FingerprintLayout.of(outlines(FingerprintFixtures.world(133)))
                l.layers.forEachIndexed { i, y -> y.contours.forEachIndexed { k, c -> if (c.inArtwork) y.detail.forEachIndexed { d, a -> val v = a[k]
                    for (n in v.indices) { val p = v[n]; val q = v[(n + 1) % v.size]; val g = kotlin.math.hypot(l.art[2*p] - l.art[2*q], l.art[2*p+1] - l.art[2*q+1]); if (d == 0 && g > y.radius * .15f) println("$i ${y.outline.key} contour $k size ${c.size} level $d gap $g r ${y.radius}") } } } }
            }
        }
    }
}
