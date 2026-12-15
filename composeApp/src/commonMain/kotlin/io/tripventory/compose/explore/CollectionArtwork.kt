package io.tripventory.compose.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.shared.explore.UnescoKind

/** Published individual art first; a truthful category emblem while that art is unavailable. */
@Composable
internal fun CollectionArtwork(
    artKey: String?,
    categoryCode: String?,
    kind: UnescoKind?,
    visited: Boolean,
    entityType: String = "ATTRACTION",
    fallbackCategory: CollectibleCategory = CollectibleCategory.LANDMARK,
    onPublishedArt: ((Boolean) -> Unit)? = null
) {
    val category = CollectibleCategory.fromPlaceCode(categoryCode)
        ?.takeUnless { it == CollectibleCategory.LANDMARK && (kind != null || fallbackCategory != CollectibleCategory.LANDMARK) }
        ?: kind?.emblem() ?: fallbackCategory
    // Heritage colour communicates classification; ordinary category icons use a neutral accent.
    val tint = kind?.tint() ?: MaterialTheme.colorScheme.onSurfaceVariant
    val fallback: @Composable () -> Unit = {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            if (entityType == "ATTRACTION" && kind == UnescoKind.MIXED &&
                CollectibleCategory.fromPlaceCode(categoryCode).let { it == null || it == CollectibleCategory.LANDMARK }) {
                UnescoKindIcon(kind, Modifier.size(24.dp))
            } else if (entityType == "ATTRACTION") CollectibleEmblem(category, tint, Modifier.size(24.dp))
            else Icon(entityTypeIcon(entityType), contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
    }
    if (entityType == "ATTRACTION") {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
            PlaceArt(artKey, category, if (visited) InkState.INKED else InkState.GHOST, 44.dp,
                reducedMotion = true, missingArt = {
                    if (kind == UnescoKind.MIXED && (categoryCode == null || categoryCode == "LANDMARK"))
                        UnescoKindIcon(kind, Modifier.size(24.dp))
                    else CollectibleEmblem(category, tint, Modifier.size(24.dp))
                },
                emphasizeGhost = true, onPublishedArt = onPublishedArt)
        }
    } else fallback()
}
