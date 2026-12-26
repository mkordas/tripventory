package io.tripventory.compose.art

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.domain.RarityTier

/**
 * Offscreen bitmap rasterizer backed by the same [drawPlaceArt] function as [PlaceArt].
 * Used by map symbol adapters, contact-sheet tooling, and golden render tests.
 */
object PlaceArtRasterizer {
    /** Pinned signature from `docs/architecture/EXPLORE_ARCHITECTURE.md#renderer`. */
    fun bitmap(artKey: String, state: InkState, sizePx: Int): ImageBitmap =
        bitmap(artKey = artKey, state = state, sizePx = sizePx, darkTheme = true)

    fun bitmap(
        artKey: String?,
        state: InkState,
        sizePx: Int,
        darkTheme: Boolean = true,
        lod: ArtLod = ArtLod.forSizePx(sizePx),
        rarity: RarityTier? = null,
        postmark: Postmark? = null,
        progress: Float = 1f,
        category: CollectibleCategory? = null,
        store: PlaceArtStore = PlaceArtStore.default
    ): ImageBitmap = renderDrawing(
        drawing = store.getSyncOrNull(artKey),
        category = category,
        state = state,
        sizePx = sizePx,
        darkTheme = darkTheme,
        lod = lod,
        rarity = rarity,
        postmark = postmark,
        progress = progress
    )

    fun renderDrawing(
        drawing: PlaceArtDrawing?,
        state: InkState,
        sizePx: Int,
        darkTheme: Boolean = true,
        lod: ArtLod = ArtLod.forSizePx(sizePx),
        rarity: RarityTier? = null,
        postmark: Postmark? = null,
        progress: Float = 1f,
        category: CollectibleCategory? = null,
        mapOutline: Boolean = false,
    ): ImageBitmap {
        require(sizePx > 0) { "sizePx must be > 0, got $sizePx" }
        val target = ImageBitmap(sizePx, sizePx)
        val canvas = Canvas(target)
        val drawScope = CanvasDrawScope()
        val size = Size(sizePx.toFloat(), sizePx.toFloat())
        drawScope.draw(
            density = Density(1f, 1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = size
        ) {
            drawPlaceArt(
                drawing = drawing,
                category = category,
                state = state,
                lod = lod,
                darkTheme = darkTheme,
                rarity = rarity,
                postmark = postmark,
                progress = progress,
                mapOutline = mapOutline,
            )
        }
        return target
    }
}
