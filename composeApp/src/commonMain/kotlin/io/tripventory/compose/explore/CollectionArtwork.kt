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
import io.tripventory.compose.icons.CollectibleEmblems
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
    onPublishedArt: ((Boolean) -> Unit)? = null,
    thumbnailCategoryCode: String? = null,
    artInkState: InkState? = null,
) {
    val category = CollectibleCategory.fromPlaceCode(categoryCode)
        ?.takeUnless { it == CollectibleCategory.LANDMARK &&
            (thumbnailCategoryCode != null || kind != null || fallbackCategory != CollectibleCategory.LANDMARK) }
        ?: CollectibleCategory.fromPlaceCode(thumbnailCategoryCode)
        ?: kind?.emblem() ?: fallbackCategory
    // Heritage classification has priority. Otherwise use the existing semantic palette for recognisable category families.
    val tint = kind?.tint() ?: when (category) {
        CollectibleCategory.NATIONAL_PARK, CollectibleCategory.LANDSCAPE, CollectibleCategory.ISLAND ->
            io.tripventory.compose.TripventorySemanticColors.success
        CollectibleCategory.CASTLE, CollectibleCategory.MONUMENT, CollectibleCategory.SACRED,
        CollectibleCategory.RUINS, CollectibleCategory.OLD_TOWN, CollectibleCategory.PREHISTORIC,
        CollectibleCategory.DESERT -> MaterialTheme.colorScheme.tertiary
        CollectibleCategory.WATERFALL, CollectibleCategory.RIVER, CollectibleCategory.LAKE, CollectibleCategory.GLACIER, CollectibleCategory.TRANSPORT_HUB ->
            MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val pictogram = if (entityType == "ATTRACTION") CollectibleEmblems.collectionPictogram(artKey) else null
    // Give rock, water and woodland silhouettes distinct tones. Keep the published
    // drawing and the heritage classification independent of the fallback icon.
    val emblemTint = when (artKey) {
        "sight-arches", "sight-zion", "sight-ngorongoro", "sight-amboseli",
        "sight-etosha", "sight-kruger", "sight-serengeti" -> MaterialTheme.colorScheme.tertiary
        "sight-banff", "sight-jasper", "sight-plitvice-lakes", "sight-fiordland",
        "sight-glacier-national-park", "sight-vatnajokull", "sight-everglades",
        "sight-kakadu", "sight-okavango-delta", "sight-chitwan" -> MaterialTheme.colorScheme.primary
        else -> tint
    }
    val fallback: @Composable () -> Unit = {
        if (pictogram != null) {
            Icon(pictogram, contentDescription = null, tint = emblemTint, modifier = Modifier.size(32.dp))
        } else if (entityType == "ATTRACTION" && kind == UnescoKind.MIXED &&
            thumbnailCategoryCode == null &&
            CollectibleCategory.fromPlaceCode(categoryCode).let { it == null || it == CollectibleCategory.LANDMARK }) {
            UnescoKindIcon(kind, Modifier.size(24.dp))
        } else if (entityType == "ATTRACTION") {
            val neutralCategory = if (category == CollectibleCategory.SACRED) CollectibleCategory.MONUMENT else category
            CollectibleEmblem(neutralCategory, tint, Modifier.size(24.dp))
        }
        else Icon(entityTypeIcon(entityType), contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
        .background(emblemTint.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
        if (entityType == "ATTRACTION") {
            PlaceArt(artKey, category, artInkState ?: if (visited) InkState.INKED else InkState.GHOST, 44.dp,
                reducedMotion = true, missingArt = fallback, onArtReady = onPublishedArt)
        } else fallback()
    }
}
