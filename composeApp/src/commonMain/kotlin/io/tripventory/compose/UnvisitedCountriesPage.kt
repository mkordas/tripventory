package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.CountryRarity
import kotlinx.coroutines.launch

/** Unvisited countries, the most visited (easiest to reach) first; countries without an estimate come last, then by name. */
internal fun easiestFirst(countries: List<CountryItemDto>): List<CountryItemDto> =
    countries.distinctBy { it.geoEntityId }.sortedWith(compareByDescending<CountryItemDto> { it.annualVisitors ?: -1L }.thenBy { it.name.lowercase() })

/**
 * The list behind the "world visited" banner: every country still missing under the user's country definition, easiest first.
 * It floats over the Overview so it is easy to leave from any scroll position: the close button stays in a fixed header, a tap
 * on the dimmed space beside the sheet closes it, Escape and the system back gesture close it, and a "back to top" button
 * appears once the list is scrolled.
 */
@Composable
internal fun UnvisitedCountriesDialog(unvisited: List<CountryItemDto>, onClose: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val quickActions = LocalPlaceQuickActions.current
    val sorted = remember(unvisited) { easiestFirst(unvisited) }
    // Closing can be asked for twice in one frame (button, backdrop and Escape); only the first one counts.
    var closing by remember { mutableStateOf(false) }
    val close = { if (!closing) { closing = true; onClose() } }
    var selectedCountry by remember(unvisited) { mutableStateOf<CountryItemDto?>(null) }
    val activeCountry = selectedCountry
    if (activeCountry != null && quickActions != null) {
        UnvisitedPlaceActionDialog(
            target = PlaceActionTarget.Country(
                mapKey = activeCountry.mapKey,
                name = activeCountry.name,
                countryItem = activeCountry,
            ),
            actions = quickActions,
            onDismiss = { selectedCountry = null },
            onNavigateAway = {
                selectedCountry = null
                close()
            },
        )
        return
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 6 } }
    // Like every other popup in the app, kept out of text selection (a selection container around a popup layer can hang the web build).
    androidx.compose.foundation.text.selection.DisableSelection { Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = true)) {
        // The whole window is the dimmed backdrop: a tap on it (left or right of the sheet, above or below) closes the list.
        Box(
            Modifier.fillMaxSize()
                .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { close(); true } else false }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = { close() })
                .padding(horizontal = 12.dp, vertical = 24.dp)
                .testTag("overview-unvisited-backdrop"),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 16.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                // Swallows taps so touching the sheet itself never closes it.
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .testTag("overview-unvisited")
            ) {
                Box {
                    Column {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${strings.text(UiTextWorld.OVERVIEW_UNVISITED_TITLE)} · ${sorted.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                Text(strings.text(UiTextWorld.OVERVIEW_UNVISITED_SUBTITLE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(
                                onClick = { focus.clearFocus(force = true); close() },
                                modifier = Modifier.semantics { contentDescription = strings.text(UiTextWorld.OVERVIEW_UNVISITED_CLOSE) }.testTag("overview-unvisited-back")
                            ) { Text("✕  " + strings.text(UiTextWorld.OVERVIEW_UNVISITED_CLOSE)) }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        if (sorted.isEmpty()) Text(strings.text(UiTextWorld.OVERVIEW_UNVISITED_NONE), modifier = Modifier.padding(20.dp).testTag("overview-unvisited-none"))
                        val openProfile = io.tripventory.compose.countryprofile.LocalOpenCountryProfile.current
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                            itemsIndexed(sorted) { index, country ->
                                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                val canClick = quickActions != null || openProfile != null
                                Row(
                                    Modifier.fillMaxWidth()
                                        .then(
                                            if (canClick) Modifier.clickable(role = Role.Button) {
                                                focus.clearFocus(force = true)
                                                if (quickActions != null) selectedCountry = country
                                                else { close(); openProfile?.invoke(country.mapKey) }
                                            } else Modifier
                                        )
                                        .padding(vertical = 8.dp).testTag("overview-unvisited-row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CountryFlag(country, Modifier.size(width = 36.dp, height = 26.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(country.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text(strings.visitorsLine(country.annualVisitors), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    CountryRarity.of(country.annualVisitors)?.let { RarityBadge(it.tier) }
                                    if (canClick) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (scrolled) ExtendedFloatingActionButton(
                        onClick = { scope.launch { listState.animateScrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("overview-unvisited-top")
                    ) { Text("↑  " + strings.text(UiTextWorld.OVERVIEW_UNVISITED_TOP)) }
                }
            }
        }
    } }
}
