package io.tripventory.compose.story

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems

/** Story cards use a recognizable catalogue pictogram while the actual canonical art is unavailable.
 * The signature renderer and its globally reviewed fallback remain unchanged.
 */
@Composable
internal fun StoryPlaceArt(
    artKey: String?,
    category: CollectibleCategory?,
    state: InkState,
    size: Dp,
    darkTheme: Boolean = true,
    plateBackground: Boolean = false,
    contentDescription: String? = null,
) {
    val pictogram = CollectibleEmblems.collectionPictogram(artKey)
    val fallback: (@Composable () -> Unit)? = if (pictogram != null) {
        {
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = pictogram,
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.68f),
                    tint = if (state == InkState.GHOST || state == InkState.WANT) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.90f)
                    } else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else null
    PlaceArt(
        artKey = artKey,
        category = category,
        state = state,
        size = size,
        darkTheme = darkTheme,
        plateBackground = plateBackground,
        contentDescription = contentDescription,
        missingArt = fallback,
    )
}
