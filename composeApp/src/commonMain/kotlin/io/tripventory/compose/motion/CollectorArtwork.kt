package io.tripventory.compose.motion

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.accent
import io.tripventory.compose.art.ArtLod
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.drawPlaceArt
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.RarityTier

internal sealed interface CollectorMark {
    data class Icon(val vector: ImageVector) : CollectorMark
    data class Emblem(val category: CollectibleCategory, val tier: RarityTier? = null) : CollectorMark
    data class Flag(val country: CountryItemDto) : CollectorMark
    data class Place(
        val artKey: String?,
        val state: InkState = InkState.INKED,
        val category: CollectibleCategory? = null,
        val rarity: RarityTier? = null,
        val postmark: Postmark? = null,
        val progress: Float = 1f,
        val size: Dp = 64.dp
    ) : CollectorMark
}

/** Common preview artwork using the app's catalogue flag, emblem, and place-art assets. */
@Composable
internal fun CollectorArtwork(mark: CollectorMark, palette: CollectorPalette, modifier: Modifier = Modifier) {
    when (mark) {
        is CollectorMark.Icon -> Icon(mark.vector, contentDescription = null, modifier = modifier, tint = palette.accent)
        is CollectorMark.Emblem -> Icon(
            CollectibleEmblems.of(mark.category), contentDescription = null,
            modifier = modifier, tint = mark.tier?.accent() ?: palette.accent
        )
        is CollectorMark.Flag -> CountryFlag(mark.country, modifier)
        is CollectorMark.Place -> PlaceArt(
            artKey = mark.artKey,
            category = mark.category,
            state = mark.state,
            size = mark.size,
            rarity = mark.rarity,
            postmark = mark.postmark,
            progress = mark.progress,
            modifier = modifier
        )
    }
}

/** A resolved Place mark occupies the same square in the preview and offscreen export. */
internal data class PlacedStamp(val rect: Rect, val mark: CollectorMark.Place, val drawing: PlaceArtDrawing?)

internal fun DrawScope.drawStamp(stamp: PlacedStamp) {
    val (box, mark, drawing) = stamp
    inset(box.left, box.top, size.width - box.right, size.height - box.bottom) {
        drawPlaceArt(
            drawing, mark.category, mark.state, ArtLod.forSize(mark.size), darkTheme = true,
            rarity = mark.rarity, postmark = mark.postmark, progress = mark.progress,
        )
    }
}
