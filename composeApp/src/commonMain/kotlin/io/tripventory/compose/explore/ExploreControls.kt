package io.tripventory.compose.explore

import io.tripventory.compose.UiTextQuickCapture
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld

private val PillShape = RoundedCornerShape(17.dp)

/** Compact Explore filter: a 34 dp face inside the standard 48 dp touch target. */
@Composable
internal fun ExplorePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val content = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    Box(
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.Checkbox, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = PillShape,
            color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = content,
            border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.7f)) else null,
        ) {
            Row(
                modifier = Modifier.heightIn(min = 34.dp).padding(horizontal = 13.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leading?.invoke()
                icon?.let { Icon(it, contentDescription = null, tint = content, modifier = Modifier.size(15.dp)) }
                DisableSelection {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Wrapping row of [ExplorePill]s. Interactive targets never overlap; the face remains compact.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExplorePillRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) { content() }
}

/** Quiet heading for one group of controls in the filter panel. */
@Composable
internal fun ExploreSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
        modifier = modifier.padding(top = 6.dp),
    )
}

/** Equal 48 dp icon action used by every compact control beside the search field. */
@Composable
internal fun ExploreToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    count: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.7f)) else null,
        modifier = modifier.size(48.dp).semantics {
            role = Role.Button
            contentDescription = label
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            if (count > 0) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                ) {
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/** The single (i) for map sources and technical notes, so credits stay one tap away but off the map. */
@Composable
internal fun ExploreInfoButton(modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    var open by remember { mutableStateOf(false) }
    val title = strings.text(UiTextWorld.EXPLORE_INFO_TITLE)
    IconButton(
        onClick = { open = true },
        modifier = modifier.size(48.dp).semantics { contentDescription = title }.testTag("explore-info"),
    ) {
        Icon(
            StatIcons.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
    if (!open) return
    DisableSelection {
        AlertDialog(
            onDismissRequest = { open = false },
            modifier = Modifier.testTag("explore-info-dialog"),
            title = { Text(title, style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf(UiTextWorld.EXPLORE_INFO_LOCATION, UiTextWorld.EXPLORE_INFO_SOLAR)
                        .forEach { Text(strings.text(it), style = MaterialTheme.typography.bodyMedium) }
                    TextButton(
                        onClick = { uriHandler.openUri("https://www.geonames.org/") },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-info-geonames"),
                    ) { Text(strings.text(UiText.GEO_CREDIT), style = MaterialTheme.typography.labelMedium) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { open = false },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-info-close"),
                ) { Text(strings.text(UiText.DISMISS)) }
            },
        )
    }
}

/** Quick capture and Settings, kept beside the Explore tools instead of on a title row of their own. */
@Composable
internal fun ExploreGlobalActions(onQuickCapture: (() -> Unit)?, onOpenSettings: (() -> Unit)?) {
    val strings = LocalUiStrings.current
    onQuickCapture?.let { capture ->
        IconButton(onClick = capture, modifier = Modifier.size(48.dp).testTag("global-quick-capture")) {
            Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
        }
    }
    onOpenSettings?.let { openSettings ->
        IconButton(onClick = openSettings, modifier = Modifier.size(48.dp).testTag("navigation-options")) {
            Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
        }
    }
}

/** Title row for screens too narrow, or text too large, to fit every action beside the search field. */
@Composable
internal fun ExplorePhoneHeader(onQuickCapture: (() -> Unit)?, onOpenSettings: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().testTag("explore-phone-header"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            LocalUiStrings.current.text(UiText.NAV_EXPLORE),
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        ExploreGlobalActions(onQuickCapture, onOpenSettings)
    }
}
