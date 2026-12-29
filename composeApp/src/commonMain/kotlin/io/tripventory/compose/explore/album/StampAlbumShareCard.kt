package io.tripventory.compose.explore.album

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.PlaceArtRasterizer
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.encodePng
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.compose.wrapped.palette
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.explore.InkState
import kotlinx.coroutines.launch
import io.tripventory.compose.art.InkState as ArtInkState

/**
 * 9:16 Stamp Album share card export panel (`TV-828`).
 *
 * Uses the existing Studio export path ([WrappedFormat.STORY_9_16], [CollectorPalette],
 * [PlaceArtRasterizer], [encodePng], [rememberSaveBinaryFile]).
 * Never includes coordinates, user IDs, or points, and enforces [PrivacySettingsResponseDto].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StampAlbumSharePanel(
    page: StampAlbumPageData,
    title: String,
    subtitle: String,
    milestoneLabel: String?,
    privacySettings: PrivacySettingsResponseDto?,
    onOpenPrivacySettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) return
    val strings = LocalUiStrings.current
    val artStore = LocalPlaceArtStore.current
    val measurer = rememberTextMeasurer()
    val saveFile = rememberSaveBinaryFile()
    val scope = rememberCoroutineScope()

    val policy = remember(privacySettings) { AlbumSharePolicy.evaluate(privacySettings) }
    var hideDates by remember(page.scope, policy.allowPostmarkDates) {
        mutableStateOf(!policy.allowPostmarkDates)
    }
    var busy by remember(page.scope) { mutableStateOf(false) }
    var statusMessage by remember(page.scope) { mutableStateOf<String?>(null) }

    fun exportCard(share: Boolean) {
        if (busy) return
        if (share && !policy.canShareExternally) {
            statusMessage = strings.text(UiTextWorld.EXPLORE_ALBUM_PRIVACY_ONLY_ME)
            return
        }
        busy = true
        statusMessage = null
        scope.launch {
            try {
                val payload = StampAlbumEngine.buildSharePayload(
                    page = page,
                    title = title,
                    subtitle = subtitle,
                    milestoneLabel = milestoneLabel,
                    policy = policy,
                    userHideDates = hideDates,
                )
                val drawings = LinkedHashMap<String, PlaceArtDrawing>()
                for (tile in payload.tiles) {
                    val key = tile.artKey?.takeIf(String::isNotBlank) ?: continue
                    if (key !in drawings) {
                        cancellableRunCatching { artStore.get(key) }.getOrNull()?.let { drawings[key] = it }
                    }
                }
                val fileName = albumCardFileName(payload)
                val ok = cancellableRunCatching {
                    val bitmap = renderStampAlbumShareCard(
                        payload = payload,
                        drawings = drawings,
                        brand = strings.text(UiTextWrapped.BRAND),
                        progressText = strings.text(
                            UiTextWorld.EXPLORE_ALBUM_INKED_OF,
                            strings.integer(payload.inked.toLong()),
                            strings.integer(payload.total.toLong()),
                        ),
                        editionText = strings.text(UiTextWorld.EXPLORE_ALBUM_EDITION, payload.catalogueEdition),
                        goldSealText = if (payload.isComplete) strings.text(UiTextWorld.EXPLORE_ALBUM_GOLD_SEAL) else null,
                        measurer = measurer,
                    )
                    encodePng(bitmap)?.let { bytes -> saveFile(fileName, "image/png", bytes, share) } == true
                }.getOrDefault(false)
                statusMessage = if (ok) {
                    strings.text(UiTextWorld.EXPLORE_ALBUM_CARD_SAVED, fileName)
                } else {
                    strings.text(UiTextWorld.EXPLORE_ALBUM_CARD_FAILED)
                }
            } finally {
                busy = false
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth().testTag("stamp-album-share-panel"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_ALBUM_EXPORT_CARD),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (!policy.canShareExternally) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_ALBUM_PRIVACY_ONLY_ME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("stamp-album-privacy-notice"),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Checkbox(
                        checked = hideDates,
                        onCheckedChange = { hideDates = it },
                        modifier = Modifier.testTag("stamp-album-hide-dates"),
                    )
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_ALBUM_HIDE_DATES),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { exportCard(share = true) },
                    enabled = !busy && policy.canShareExternally,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-share-button"),
                ) {
                    Text(strings.text(UiTextWorld.EXPLORE_ALBUM_SHARE_CARD))
                }
                OutlinedButton(
                    onClick = { exportCard(share = false) },
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-save-button"),
                ) {
                    Text(strings.text(UiTextWorld.EXPLORE_ALBUM_SAVE_CARD))
                }
                if (!policy.canShareExternally && onOpenPrivacySettings != null) {
                    TextButton(
                        onClick = onOpenPrivacySettings,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-privacy-settings"),
                    ) {
                        Text(strings.text(UiTextWorld.EXPLORE_ALBUM_PRIVACY_SETTINGS))
                    }
                }
            }
            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("stamp-album-share-status"),
                )
            }
        }
    }
}

internal fun albumCardFileName(payload: StampAlbumSharePayload): String {
    val format = WrappedFormat.STORY_9_16
    val slug = payload.scopeCode.lowercase().replace(Regex("[^a-z0-9_-]"), "-")
    return "tripventory-album-${payload.scopeKind.routeSegment}-$slug-${format.widthPx}x${format.heightPx}.png"
}

/**
 * Renders a 9:16 (1080×1920) Studio-styled Stamp Album share card offscreen.
 * Uses only [StampAlbumSharePayload] (zero coordinates, zero user IDs, zero points).
 */
internal fun renderStampAlbumShareCard(
    payload: StampAlbumSharePayload,
    drawings: Map<String, PlaceArtDrawing>,
    brand: String,
    progressText: String,
    editionText: String,
    goldSealText: String?,
    measurer: TextMeasurer,
): ImageBitmap {
    val format = WrappedFormat.STORY_9_16
    val width = format.widthPx
    val height = format.heightPx
    val density = Density(1f, 1f)
    val size = Size(width.toFloat(), height.toFloat())
    val bitmap = ImageBitmap(width, height)

    val palette: CollectorPalette = when {
        payload.isComplete -> WrappedSlideKind.COLLECTOR_CARD.palette()
        payload.scopeKind == AlbumScopeKind.SET -> WrappedSlideKind.WORLD_SET_MILESTONE.palette()
        payload.scopeKind == AlbumScopeKind.CONTINENT -> WrappedSlideKind.ATLAS_COVER.palette()
        else -> WrappedSlideKind.YEAR_PASSPORT.palette()
    }

    val tileBitmaps = payload.tiles.map { tile ->
        val artState = when (tile.inkState) {
            InkState.INKED -> ArtInkState.INKED
            InkState.GO_AGAIN -> ArtInkState.GO_AGAIN
            InkState.WANT -> ArtInkState.WANT
            InkState.GHOST -> ArtInkState.GHOST
        }
        val drawing = tile.artKey?.let { drawings[it] }
        val postmark = if (tile.postmarkDate != null) Postmark(tile.placeName, tile.postmarkDate) else null
        drawing?.let { PlaceArtRasterizer.renderDrawing(it, artState, 176, postmark = postmark) }
    }

    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), size) {
        drawRect(Brush.verticalGradient(listOf(palette.top, palette.bottom)))

        // Outer passport frame
        val frameMargin = 48f
        val frameW = width - frameMargin * 2f
        val frameH = height - frameMargin * 2f
        drawRoundRect(
            color = Color(0xFF0E1420).copy(alpha = 0.55f),
            topLeft = Offset(frameMargin, frameMargin),
            size = Size(frameW, frameH),
            cornerRadius = CornerRadius(40f),
        )
        drawRoundRect(
            color = palette.accent.copy(alpha = if (payload.isComplete) 0.72f else 0.32f),
            topLeft = Offset(frameMargin, frameMargin),
            size = Size(frameW, frameH),
            cornerRadius = CornerRadius(40f),
            style = Stroke(width = if (payload.isComplete) 4f else 2f),
        )

        val paper = Color(0xFFF5F3EC)
        val muted = Color(0xFFB5C0D0)
        val gold = Color(0xFFF5C95C)

        fun drawCenteredText(
            value: String,
            sizeSp: Int,
            y: Float,
            color: Color = paper,
            weight: FontWeight = FontWeight.Medium,
            maxLines: Int = 1,
            maxWidth: Int = width - 160,
        ): Float {
            val layout = measurer.measure(
                AnnotatedString(value),
                style = TextStyle(
                    color = color,
                    fontSize = sizeSp.sp,
                    fontWeight = weight,
                    textAlign = TextAlign.Center,
                ),
                overflow = TextOverflow.Ellipsis,
                maxLines = maxLines,
                constraints = Constraints(maxWidth = maxWidth),
                density = density,
            )
            val x = (width - layout.size.width) / 2f
            drawText(layout, topLeft = Offset(x, y))
            return y + layout.size.height
        }

        var y = 104f
        y = drawCenteredText(brand.uppercase(), 30, y, palette.accent, FontWeight.ExtraBold) + 18f
        y = drawCenteredText(payload.subtitle.uppercase(), 24, y, muted, FontWeight.SemiBold) + 20f
        y = drawCenteredText(payload.title, 58, y, paper, FontWeight.ExtraBold, maxLines = 2) + 20f
        y = drawCenteredText("$progressText · ${albumProgressLabel(payload.inked, payload.total)}", 34, y, palette.accent, FontWeight.Bold) + 22f

        // Progress bar
        val barW = 720f
        val barX = (width - barW) / 2f
        val barH = 16f
        val fraction = if (payload.total <= 0) 0f else (payload.inked.toFloat() / payload.total).coerceIn(0f, 1f)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.14f),
            topLeft = Offset(barX, y),
            size = Size(barW, barH),
            cornerRadius = CornerRadius(8f),
        )
        if (fraction > 0f) {
            drawRoundRect(
                color = if (payload.isComplete) gold else palette.accent,
                topLeft = Offset(barX, y),
                size = Size(barW * fraction, barH),
                cornerRadius = CornerRadius(8f),
            )
        }
        y += barH + 24f

        val badgeText = goldSealText ?: payload.milestoneLabel
        if (!badgeText.isNullOrBlank()) {
            y = drawCenteredText(
                badgeText,
                26,
                y,
                if (payload.isComplete) gold else paper,
                FontWeight.Bold,
            ) + 28f
        } else {
            y += 16f
        }

        // 3×4 Stamp miniature grid
        val cols = 3
        val gap = 24f
        val gridPadding = 96f
        val cellW = (width - gridPadding * 2f - gap * (cols - 1)) / cols
        val cellH = 264f
        val maxGridY = height - 180f

        payload.tiles.forEachIndexed { idx, tile ->
            val col = idx % cols
            val row = idx / cols
            val cx = gridPadding + col * (cellW + gap)
            val cy = y + row * (cellH + gap)
            if (cy + cellH > maxGridY) return@forEachIndexed

            val inked = tile.inkState == InkState.INKED || tile.inkState == InkState.GO_AGAIN
            val tileBorder = when {
                inked -> palette.accent.copy(alpha = 0.65f)
                tile.inkState == InkState.WANT -> Color(0xFFF59E0B).copy(alpha = 0.55f)
                else -> Color.White.copy(alpha = 0.15f)
            }
            drawRoundRect(
                color = Color(0xFF172030).copy(alpha = if (inked) 0.92f else 0.55f),
                topLeft = Offset(cx, cy),
                size = Size(cellW, cellH),
                cornerRadius = CornerRadius(24f),
            )
            drawRoundRect(
                color = tileBorder,
                topLeft = Offset(cx, cy),
                size = Size(cellW, cellH),
                cornerRadius = CornerRadius(24f),
                style = Stroke(width = 2f),
            )

            val artBmp = tileBitmaps[idx]
            if (artBmp != null) {
                val artX = cx + (cellW - artBmp.width) / 2f
                drawImage(artBmp, topLeft = Offset(artX, cy + 16f))
            }

            val nameLayout = measurer.measure(
                AnnotatedString(tile.placeName),
                style = TextStyle(
                    color = if (inked) paper else muted,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                ),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = (cellW - 24f).toInt()),
                density = density,
            )
            drawText(
                nameLayout,
                topLeft = Offset(cx + (cellW - nameLayout.size.width) / 2f, cy + cellH - 60f),
            )
            tile.postmarkDate?.let { dateStr ->
                val dateLayout = measurer.measure(
                    AnnotatedString(dateStr),
                    style = TextStyle(
                        color = palette.accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    ),
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = (cellW - 24f).toInt()),
                    density = density,
                )
                drawText(
                    dateLayout,
                    topLeft = Offset(cx + (cellW - dateLayout.size.width) / 2f, cy + cellH - 32f),
                )
            }
        }

        // Footer: catalogue edition only (no coordinates, no user identifiers, no points)
        drawCenteredText(editionText, 22, height - 122f, muted, FontWeight.Medium)
    }
    return bitmap
}
