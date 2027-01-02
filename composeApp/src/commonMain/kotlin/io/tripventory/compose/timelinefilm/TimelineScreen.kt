package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedFilterCard
import io.tripventory.shared.domain.timeline.TimelineProblem

/** Whether this device makes the film. Asked before any file is chosen, because a file cannot move to another browser with the person. */
internal enum class TimelineAbility { ASKING, YES, NO }

/**
 * The page of Google Timeline: a file becomes a film that can be downloaded, and, only when the person asks for it, some of
 * its visits become part of the account. [placesFirst] opens the findings before the film for people who came to import.
 */
@Composable
internal fun TimelineScreen(
    desk: TimelineDesk, account: TimelineAccount?, placesFirst: Boolean, onBack: () -> Unit, onSignIn: (() -> Unit)?, notice: String?, link: String?,
    saveFile: (String, String, ByteArray, Boolean) -> Boolean, recorder: TimelineRecorder? = rememberTimelineRecorder(),
    chooser: @Composable ((TimelineSource?) -> Unit) -> (() -> Unit) = { rememberTimelineChooser(onChosen = it) },
    photos: @Composable ((List<TimelinePhotoFile>) -> Unit) -> (() -> Unit)? = { rememberTimelinePhotoChooser(it) },
    sessionCurrent: () -> Boolean = { true },
) {
    val strings = LocalUiStrings.current
    var ability by remember(recorder) { mutableStateOf(if (recorder == null) TimelineAbility.NO else TimelineAbility.ASKING) }
    LaunchedEffect(recorder) { if (recorder != null) ability = if (recorder.able()) TimelineAbility.YES else TimelineAbility.NO }
    val choose = guardedTimelineChooser(desk, sessionCurrent, chooser, desk::open)
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("timeline-page"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 1120.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("timeline-back"), colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.text("timeline.ui.back"), modifier = Modifier.size(20.dp))
                    }
                    Text(strings.text(if (desk.phase == TimelinePhase.Ready) "timeline.title" else "timeline.ui.promise"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                    if (desk.phase == TimelinePhase.Ready) TextButton(onClick = desk::clear, modifier = Modifier.testTag("timeline-another")) { Text(strings.text("timeline.ui.another")) }
                }
                if (notice != null && account == null) Text(notice, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("timeline-sign-in-notice"))
                if (account != null && account.current()) TimelineReceiptPanel(account) { result ->
                    desk.import.saved?.takeIf { it.operationId == result.operationId }?.let { saved ->
                        desk.import.saved = TimelineSaved(saved.operationId, saved.visits, saved.gained, result.retainedVisits)
                        desk.import.compared = null
                    }
                }
                when (val phase = desk.phase) {
                    TimelinePhase.Start -> TimelineStart(ability, null, choose, desk::openDemo)
                    is TimelinePhase.Failed -> TimelineStart(ability, phase.problem, choose, desk::openDemo)
                    is TimelinePhase.Working -> TimelineWorking(phase.percent, desk::cancel)
                    TimelinePhase.Ready -> TimelineStudio(desk, account, placesFirst, ability, recorder, onSignIn, link, saveFile, chooser, photos, sessionCurrent)
                }
            }
        }
    }
}

@Composable
private fun TimelineStart(ability: TimelineAbility, problem: TimelineProblem?, onChoose: () -> Unit, onDemo: () -> Unit) {
    val strings = LocalUiStrings.current
    var how by remember { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(strings.text("timeline.ui.intro"), style = MaterialTheme.typography.bodyLarge)
        WrappedFilterCard {
            if (problem != null) Text(strings.text("timeline.ui.problem_${problem.name.lowercase()}"), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("timeline-problem").semantics { liveRegion = LiveRegionMode.Polite })
            when (ability) {
                TimelineAbility.ASKING -> StudioNote(strings.text("timeline.ui.checking"), "timeline-ability")
                TimelineAbility.YES -> StudioNote(strings.text("timeline.ui.able"), "timeline-ability")
                TimelineAbility.NO -> StudioNote(strings.text("timeline.ui.unable"), "timeline-ability", warning = true)
            }
            Button(onClick = onChoose, enabled = ability != TimelineAbility.ASKING, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("timeline-choose")) { Text(strings.text("timeline.ui.choose")) }
            OutlinedButton(onClick = onDemo, enabled = ability != TimelineAbility.ASKING, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-demo")) { Text(strings.text("timeline.ui.demo")) }
            StudioNote(strings.text("timeline.ui.local"), "timeline-local")
        }
        StudioDrawer(strings.text("timeline.ui.how"), StatIcons.Info, how, "timeline-how", { how = !how }) {
            for (key in listOf("how_android", "how_iphone", "how_note")) Text(strings.text("timeline.ui.$key"), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun TimelineWorking(percent: Int?, onCancel: () -> Unit) {
    val strings = LocalUiStrings.current
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
        Text(if (percent == null) strings.text("timeline.ui.analysing") else strings.text("timeline.ui.reading", percent), modifier = Modifier.testTag("timeline-working"))
        OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-cancel")) { Text(strings.text(UiText.COMMON_CANCEL)) }
    }
}
