package io.tripventory.compose.globe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import io.tripventory.compose.CUSTOM_FLAGS
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.countryFlagArtworkKey
import io.tripventory.compose.drawCustomFlag
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineReadCache

/** Flag of the country where a place lies: bundled artwork where the emoji does not exist or looks wrong, otherwise the emoji. */
@Immutable
internal data class GlobeFlag(val emoji: String?, val artwork: String?) {
    companion object {
        fun of(emoji: String?, countryKey: String?, assetKey: String?): GlobeFlag? {
            val artwork = countryFlagArtworkKey(countryKey, assetKey)?.takeIf { it in CUSTOM_FLAGS }
            return if (artwork == null && emoji == null) null else GlobeFlag(emoji, artwork)
        }
    }
}

/** Draws [flag] into [box]. [font] holds the bundled flag glyphs, so the picture is the same whatever emoji font the device has. */
internal fun DrawScope.drawGlobeFlag(flag: GlobeFlag, box: Rect, measurer: TextMeasurer, font: FontFamily, alpha: Float = 1f) {
    if (alpha <= 0f) return
    if (flag.artwork != null) {
        val clip = Path().apply { addRoundRect(RoundRect(box, CornerRadius(box.height * 0.16f))) }
        drawIntoCanvas { canvas ->
            canvas.saveLayer(box, Paint().apply { this.alpha = alpha })
            clipPath(clip) { inset(box.left, box.top, size.width - box.right, size.height - box.bottom) { drawCustomFlag(flag.artwork) } }
            canvas.restore()
        }
        return
    }
    val size = box.width / GLYPH_WIDTH / density / fontScale
    val glyph = measurer.measure(flag.emoji ?: return, TextStyle(fontSize = size.sp, fontFamily = font), softWrap = false, density = this)
    drawText(glyph, topLeft = Offset(box.center.x - glyph.size.width / 2f, box.center.y - glyph.size.height / 2f), alpha = alpha)
}

/** Flags by the English country name of the airport catalogue, from the country list on this device. Unknown countries have none. */
@Composable
internal fun rememberGlobeFlags(countries: Set<String>): Map<String, GlobeFlag> {
    val cache = LocalAccountReadCache.current?.second
    val flags by produceState(emptyMap(), cache, countries) {
        val listed = cancellableRunCatching { cache?.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()) }.getOrNull()?.countries.orEmpty()
        val byName = listed.associateBy { it.name.trim().lowercase() }
        value = countries.mapNotNull { name -> byName[name.trim().lowercase()]?.let { GlobeFlag.of(it.flagEmoji, it.mapKey, it.flagAssetKey) }?.let { name to it } }.toMap()
    }
    return flags
}

/** Width of a flag glyph as a part of its font size. */
private const val GLYPH_WIDTH = 1.17f
