package io.tripventory.compose.wrapped.film

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.flight.journey.JourneyGlobeIcons
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

/**
 * The film of one flight, on the page of that flight. The button is there only when the flight has a film, so it never opens an
 * empty one. The film obeys the same rules about the owner and denied history as the films in Wrapped Studio.
 */
@Composable
internal fun FlightFilmEntry(
    flightId: String, readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue, ownerCurrent: () -> Boolean, strings: UiStrings, modifier: Modifier = Modifier,
) {
    val projection = rememberTravelFilms(readCache, catalogue, ownerCurrent, flightId)
    val history = projection?.visible(readCache)
    val year = history?.films?.keys?.singleOrNull()
    var open by remember(flightId) { mutableStateOf(false) }
    if (history == null || year == null) return
    OutlinedButton({ open = true }, modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("flight-detail-open-film")) {
        Icon(JourneyGlobeIcons.Film, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(strings.text(UiTextTravelFilm.FLIGHT_OPEN))
    }
    if (!open) return
    val save = rememberSaveBinaryFile()
    val current = { projection.visible(readCache) != null }
    // The dialog has its own layout root, so its text stays out of the app-wide SelectionContainer.
    DisableSelection {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().testTag("flight-film"), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.widthIn(max = 1100.dp).fillMaxWidth().padding(vertical = 8.dp), Arrangement.End) {
                        FilledTonalIconButton({ open = false }, Modifier.size(48.dp).testTag("flight-film-close")) {
                            Icon(Icons.Filled.Close, strings.text(UiTextTravelFilm.FLIGHT_CLOSE))
                        }
                    }
                    Box(Modifier.widthIn(max = 1100.dp).weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                        TravelFilmPanel(
                            history, year, periods = {},
                            saveFilmFile = { name, bytes -> current() && save(name, "application/json", bytes, false) },
                            sourceCurrent = current, canSave = current, autoplay = true,
                        )
                    }
                }
            }
        }
    }
}
