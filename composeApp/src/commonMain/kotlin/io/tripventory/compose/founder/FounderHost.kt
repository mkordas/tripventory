package io.tripventory.compose.founder

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextFounder
import io.tripventory.shared.domain.AppRoute

/** The founder's profile, published pages, private comparison and Studio. One scrolling page with its own back button. */
@Composable
internal fun FounderHost(route: AppRoute.Founder, places: TravelDataApi, maxContentWidth: Dp, modifier: Modifier = Modifier) {
    val founder = LocalFounder.current ?: return
    key(route, founder) {
        val scroll = remember { founder.scrolls.getOrPut(route) { ScrollState(0) } }
        val section = FounderSection.of(route)
        // The Studio keeps its editor and its list side by side on wide screens; the profile pairs its opening with the map, and reading pages stay narrow.
        val width = when (section) { FounderSection.STUDIO -> maxContentWidth; null -> minOf(maxContentWidth, 1120.dp); else -> minOf(maxContentWidth, 760.dp) }
        Box(modifier.fillMaxSize().testTag("founder-page").verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = width).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                BackButton(founder)
                when (section) {
                    null -> FounderProfileScreen(founder, route)
                    FounderSection.COMPARE -> FounderCompareScreen(founder, route)
                    FounderSection.STUDIO -> FounderStudioScreen(founder, route.slug, places)
                    else -> FounderGuideScreen(founder, route, section, route.slug.orEmpty())
                }
            }
        }
    }
}

@Composable
private fun BackButton(founder: FounderScope) {
    val focus = LocalFocusManager.current
    Row(
        Modifier.testTag("founder-back").clickable(role = Role.Button) { focus.clearFocus(force = true); founder.back() }.heightIn(min = 48.dp).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(LocalUiStrings.current.text(UiTextFounder.BACK), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

/** An open group of related content: a heading and its lines, without another card around them. */
@Composable
internal fun FounderGroup(title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        content()
    }
}

/** A small line above a title that says what kind of page this is. */
@Composable
internal fun FounderKicker(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)

/** Long copy at a comfortable reading measure. */
@Composable
internal fun FounderProse(text: String) = Text(text, Modifier.widthIn(max = 620.dp), style = MaterialTheme.typography.bodyLarge, lineHeight = 27.sp)

@Composable
internal fun FounderChevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** A text link that lines up with the copy around it and keeps a full touch target. */
@Composable
internal fun FounderLink(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    val focus = LocalFocusManager.current
    Text(text, modifier.clickable(enabled = enabled, role = Role.Button) { focus.clearFocus(force = true); onClick() }
        .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically), style = MaterialTheme.typography.labelLarge, color = color)
}

@Composable
internal fun FounderNote(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
