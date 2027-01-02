package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.domain.timeline.TimelineFacts

/** Choices that change the film and nothing else. Each of them is one step that can be undone. */
@Composable
internal fun TimelineEditor(desk: TimelineDesk, facts: TimelineFacts, film: TimelineFilm?, ui: TimelineWords, locale: String, onLocale: (String) -> Unit) {
    val strings = LocalUiStrings.current
    val edits = desk.edits
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)

    desk.journey?.all.orEmpty().let { all ->
        val own = all.filter { !it.often }; val often = all.filter { it.often }.map { it.id }.toSet()
        if (all.isNotEmpty()) WrappedFilterGroup(t("trips"), "${all.count { it.id !in edits.hiddenTrips }}/${all.size}") {
            own.forEachIndexed { i, trip ->
                val hidden = trip.id in edits.hiddenTrips
                WrappedChip(ui.trip(trip), null, !hidden, "timeline-trip-$i") { desk.edit { it.copy(hiddenTrips = if (hidden) it.hiddenTrips - trip.id else it.hiddenTrips + trip.id) } }
            }
            if (often.isNotEmpty()) {
                val hidden = edits.hiddenTrips.containsAll(often)
                WrappedChip(t("trips_often", often.size), null, !hidden, "timeline-trips-often") { desk.edit { it.copy(hiddenTrips = if (hidden) it.hiddenTrips - often else it.hiddenTrips + often) } }
            }
        }
        if (all.isNotEmpty()) StudioNote(t("trips_note"), "timeline-trips-note")
    }
    WrappedFilterGroup(t("privacy")) {
        WrappedChip(t("countries_only"), null, edits.countriesOnly, "timeline-countries-only") { desk.edit { it.copy(countriesOnly = !it.countriesOnly) } }
        for (c in facts.allCountries.filter { it.key in facts.countryKeys || it.key in edits.hiddenCountries })
            WrappedChip(ui.country(c.key), null, c.key !in edits.hiddenCountries, "timeline-country-${c.key}") { desk.edit { it.copy(hiddenCountries = if (c.key in it.hiddenCountries) it.hiddenCountries - c.key else it.hiddenCountries + c.key) } }
    }
    if (film != null) {
        // Word for word what the film gives away; nothing else of the file is in it.
        var viewer by remember { mutableStateOf(false) }
        TextButton(onClick = { viewer = !viewer }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-viewer")) { Text(t("as_viewer")) }
        if (viewer) Column(Modifier.testTag("timeline-viewer-lines"), verticalArrangement = Arrangement.spacedBy(4.dp)) { film.transcript.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
    }
    StudioNote(t("privacy_note"), "timeline-privacy")
    StudioNote(t("craft_note"), "timeline-craft-note")
    WrappedFilterGroup(t("language")) {
        for (language in UiLanguages.supported) WrappedChip(language.nativeName, null, locale == language.code, "timeline-language-${language.code}") { onLocale(language.code) }
    }
}
