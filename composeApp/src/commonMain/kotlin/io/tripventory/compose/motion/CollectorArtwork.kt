package io.tripventory.compose.motion

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.RarityTier

internal sealed interface CollectorMark {
    data class Icon(val vector: ImageVector) : CollectorMark
    data class Emblem(val category: CollectibleCategory, val tier: RarityTier? = null) : CollectorMark
    data class Flag(val country: CountryItemDto) : CollectorMark
}

/** Common preview artwork using the app's catalogue flag and emblem assets. */
@Composable
internal fun CollectorArtwork(mark: CollectorMark, palette: CollectorPalette, modifier: Modifier = Modifier) {
    when (mark) {
        is CollectorMark.Icon -> Icon(mark.vector, contentDescription = null, modifier = modifier, tint = palette.accent)
        is CollectorMark.Emblem -> Icon(
            CollectibleEmblems.of(mark.category), contentDescription = null,
            modifier = modifier, tint = mark.tier?.accent() ?: palette.accent
        )
        is CollectorMark.Flag -> CountryFlag(mark.country, modifier)
    }
}
