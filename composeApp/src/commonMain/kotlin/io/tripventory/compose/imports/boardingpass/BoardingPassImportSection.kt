package io.tripventory.compose.imports.boardingpass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.imports.ImportHeading
import io.tripventory.compose.imports.ImportPanel
import io.tripventory.compose.imports.ocr.BoardingPassAdapter
import io.tripventory.compose.imports.ocr.ScanError
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.rememberToday
import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlinx.coroutines.isActive

/** Bound to the exact login that owned the capture, never merely its subject or composition. */
internal class BoardingPassLogin(val generation: GoogleLoginGeneration, val isCurrent: () -> Boolean)
internal val LocalBoardingPassLogin = staticCompositionLocalOf<BoardingPassLogin?> { null }

/**
 * Tier C import of one boarding-pass photo. Shows nothing without an [adapter], and production has none until a real
 * capture path passes gate B, so there is no dead button. The caller must drop this from composition on logout and
 * account switch. [onReview] receives date-only rows for the existing import preview; nothing is saved here.
 */
@Composable
internal fun BoardingPassImportSection(
    adapter: BoardingPassAdapter?,
    airports: Map<String, AirportSnapshotEntryDto>,
    enabled: Boolean,
    onReview: (String) -> Unit,
    onAddFlight: (() -> Unit)?,
    login: BoardingPassLogin?,
) {
    if (adapter == null || login == null || !login.isCurrent()) return
    val lifetime = rememberCoroutineScope()
    val session = remember(adapter, login) { BoardingPassSession(lifetime, adapter) { lifetime.isActive && login.isCurrent() } }
    val lifecycle = rememberMotionAppLifecycle()
    DisposableEffect(session) { onDispose { session.close() } }
    // Collected outside composition: no frames are drawn while the app is in the background.
    LaunchedEffect(session, lifecycle) {
        var seen = lifecycle.current.pauseGeneration
        snapshotFlow { lifecycle.current }.collect { now ->
            if (now.pauseGeneration != seen) session.background()
            seen = now.pauseGeneration
            if (now.inForeground) session.foreground()
        }
    }
    BoardingPassPanel(session, airports, enabled, onReview, onAddFlight)
}

@Composable
internal fun BoardingPassPanel(
    session: BoardingPassSession,
    airports: Map<String, AirportSnapshotEntryDto>,
    enabled: Boolean,
    onReview: (String) -> Unit,
    onAddFlight: (() -> Unit)?,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val today = rememberToday()
    // The tapped control may leave with its state, and must not still hold focus then.
    fun act(action: () -> Unit) { focus.clearFocus(force = true); action() }
    ImportPanel(Modifier.fillMaxWidth().testTag("boarding-pass")) {
        when (val stage = session.stage) {
            is PassStage.Review -> BoardingPassReviewCard(
                review = stage.review,
                airports = airports,
                today = today,
                enabled = enabled,
                onChange = session::update,
                onContinue = { act { session.takeCsv(stage.review, today)?.let(onReview) } },
                onDiscard = { act(session::discard) },
            )
            PassStage.Reading -> {
                ImportHeading(StatIcons.FlightTakeoff, strings.text(BoardingPassText.TITLE))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("boarding-pass-reading")
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(strings.text(BoardingPassText.READING), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedButton(
                    { act(session::cancel) }, Modifier.heightIn(min = 48.dp).testTag("boarding-pass-cancel"),
                    shape = MaterialTheme.shapes.small,
                ) { Text(strings.text(UiText.COMMON_CANCEL)) }
            }
            PassStage.Idle, is PassStage.Failed -> {
                val failed = stage as? PassStage.Failed
                ImportHeading(StatIcons.FlightTakeoff, strings.text(BoardingPassText.TITLE))
                if (failed != null) Text(
                    strings.text(failureText(failed.error)),
                    Modifier.fillMaxWidth().testTag("boarding-pass-error").semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    strings.text(BoardingPassText.HINT), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    { act(session::scan) }, Modifier.heightIn(min = 48.dp).testTag("boarding-pass-choose"),
                    enabled = enabled, shape = MaterialTheme.shapes.small,
                ) { Text(strings.text(BoardingPassText.CHOOSE)) }
                if (failed != null && onAddFlight != null) ManualFlightButton { act(onAddFlight) }
            }
        }
    }
}

@Composable
private fun ManualFlightButton(onClick: () -> Unit) {
    TextButton(onClick, Modifier.heightIn(min = 48.dp).testTag("boarding-pass-manual")) {
        Text(LocalUiStrings.current.text(UiTextImportCleanup.ROUTE_PASTE_PROSE_NOTE))
    }
}

internal fun failureText(error: ScanError?): String = when (error) {
    null -> BoardingPassText.BUSY
    ScanError.DENIED -> BoardingPassText.DENIED
    ScanError.FILE_UNAVAILABLE -> BoardingPassText.FILE_UNAVAILABLE
    ScanError.INVALID -> BoardingPassText.UNREADABLE
    ScanError.LIMIT -> BoardingPassText.TOO_LARGE
    ScanError.SELECT_CROP -> BoardingPassText.CROP
    ScanError.TIMEOUT -> BoardingPassText.TIMEOUT
    ScanError.CANCELLED -> BoardingPassText.STOPPED
}
