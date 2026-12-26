package io.tripventory.compose.wrapped

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextWrapped
import kotlin.math.roundToInt

/** The one title of the Studio, with the way back in front of it. */
@Composable
internal fun StudioHeader(intro: String?, onBack: () -> Unit) {
    val strings = LocalUiStrings.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(
            onClick = onBack, modifier = Modifier.size(48.dp).testTag("wrapped-back"),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface),
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.text(UiTextWrapped.BACK), modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f)) {
            // Large text keeps whole words in the title of a narrow phone.
            Text(strings.text(UiTextWrapped.TITLE), fontWeight = FontWeight.Bold,
                style = if (LocalDensity.current.fontScale > 1.4f) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() })
            if (intro != null) Text(intro, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal class StudioSegment(val label: String, val icon: ImageVector?, val selected: Boolean, val tag: String, val onClick: () -> Unit)

/** One bar for choices that exclude each other. Segments share the width and wrap long words instead of cutting them. */
@Composable
internal fun StudioSegments(segments: List<StudioSegment>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerLow).padding(4.dp).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (segment in segments) {
            val tint = if (segment.selected) colors.onPrimaryContainer else colors.onSurfaceVariant
            Row(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (segment.selected) colors.primaryContainer else Color.Transparent)
                    .selectable(segment.selected, role = Role.Tab, onClick = segment.onClick)
                    .testTag(segment.tag).padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
            ) {
                segment.icon?.let { Icon(it, contentDescription = null, tint = if (segment.selected) colors.primary else tint, modifier = Modifier.size(18.dp)) }
                Text(segment.label, style = MaterialTheme.typography.labelLarge, color = tint, textAlign = TextAlign.Center,
                    fontWeight = if (segment.selected) FontWeight.SemiBold else FontWeight.Medium, modifier = Modifier.weight(1f, fill = false))
            }
        }
    }
}

/** The dark stage that holds the picture and the controls that belong to it. [pictureWidth] is null on a phone, where the picture has the whole width. */
@Composable
internal fun StudioStage(pictureWidth: Dp?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (pictureWidth != null) Surface(modifier.width(pictureWidth + 48.dp), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    } else Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/**
 * The player of every Studio video: a slim scrubber over one row with the time, one clear play button and quiet side actions.
 * [tag] is the prefix of the control tags; [frame] is read inside, so the page around does not recompose with the film.
 */
@Composable
internal fun StudioTransport(
    tag: String, playing: Boolean, frame: () -> Int, lastFrame: Int, time: String, position: String,
    onToggle: () -> Unit, onSeek: (Int) -> Unit, onReplay: () -> Unit, modifier: Modifier = Modifier,
    chapters: List<Float> = emptyList(), side: @Composable () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        StudioScrubber(frame, lastFrame, chapters, onSeek, Modifier.testTag("$tag-scrub").semantics {
            contentDescription = strings.text(UiTextMotion.SCRUB)
            stateDescription = position
        })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(time, Modifier.weight(1f).testTag("$tag-counter"), color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            FilledIconButton(
                onClick = onToggle, shape = CircleShape, modifier = Modifier.size(56.dp).testTag(if (playing) "$tag-pause" else "$tag-play"),
            ) {
                Icon(if (playing) TripventoryIcons.Pause else Icons.Filled.PlayArrow, modifier = Modifier.size(30.dp),
                    contentDescription = strings.text(if (playing) UiTextMotion.PAUSE else UiTextMotion.PLAY))
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                StudioIconAction(TripventoryIcons.Replay, strings.text(UiTextMotion.REPLAY), "$tag-replay", onReplay)
                side()
            }
        }
    }
}

@Composable
internal fun StudioIconAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioScrubber(frame: () -> Int, last: Int, chapters: List<Float>, onSeek: (Int) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val slider = rememberSliderState(value = frame().toFloat(), trackRange = 0f..last.toFloat())
    LaunchedEffect(slider) { snapshotFlow(frame).collect { if (slider.value.roundToInt() != it) slider.value = it.toFloat() } }
    Slider(
        state = slider, onValueChange = { onSeek(it.roundToInt().coerceIn(0, last)) }, modifier = modifier.fillMaxWidth(),
        thumb = { Box(Modifier.size(16.dp).background(colors.primary, CircleShape).padding(4.dp).background(colors.onPrimary, CircleShape)) },
        track = {
            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                val radius = CornerRadius(size.height / 2)
                val at = size.width * (slider.value / last.coerceAtLeast(1)).coerceIn(0f, 1f)
                drawRoundRect(colors.surfaceContainerHighest, cornerRadius = radius)
                drawRoundRect(colors.primary, size = Size(at, size.height), cornerRadius = radius)
                // A notch where each part begins. Notches that would merge into a line say nothing, so they are left out.
                if (chapters.size in 2..(size.width / 9.dp.toPx()).toInt()) for (chapter in chapters) {
                    val x = size.width * chapter
                    drawLine(colors.background.copy(alpha = 0.85f), Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                }
            }
        },
    )
}

/** A fact with a quiet icon. [warning] marks what is missing or uncertain. */
@Composable
internal fun StudioNote(text: String, tag: String, warning: Boolean = false) {
    val color = if (warning) TripventorySemanticColors.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().then(if (!warning) Modifier else Modifier.clip(RoundedCornerShape(12.dp))
            .background(TripventorySemanticColors.warningContainer).padding(horizontal = 12.dp, vertical = 10.dp)),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (warning) Icons.Filled.Warning else StatIcons.Info, contentDescription = null, modifier = Modifier.size(18.dp),
            tint = if (warning) TripventorySemanticColors.warning else color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.weight(1f).testTag(tag))
    }
}

/** One quiet row that opens what most people do not need first. */
@Composable
internal fun StudioDrawer(
    title: String, icon: ImageVector, expanded: Boolean, tag: String, onToggle: () -> Unit, modifier: Modifier = Modifier,
    state: String? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLow) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).testTag(tag)
                    .semantics { if (state != null) stateDescription = state }
                    .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = colors.onSurfaceVariant)
            }
            if (expanded) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

/**
 * A value that follows the running film but changes rarely, such as its clock, so that a new frame does not rebuild the player.
 * Not derivedStateOf(): a browser run once ended on the last frame with the clock still a second behind. This compares the
 * values themselves and keeps no other cache. The cause was not reproduced.
 */
@Composable
internal fun <T> rememberFilmValue(vararg keys: Any?, read: () -> T): State<T> {
    val value = remember(*keys) { mutableStateOf(read()) }
    LaunchedEffect(value) { snapshotFlow(read).collect { value.value = it } }
    return value
}
