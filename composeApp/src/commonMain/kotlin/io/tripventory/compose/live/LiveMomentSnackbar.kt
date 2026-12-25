package io.tripventory.compose.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.cancellableRunCatching
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class LiveUndoKind { PLACE, FLIGHT }

internal data class LiveMomentSnackbarEntry(
    val sequence: Long,
    val momentId: String?,
    val circleNames: List<String>,
    val undoKind: LiveUndoKind,
    val undone: Boolean = false,
)

/**
 * In-memory controller for the 30-second live-moment Undo snackbar (TV-1060).
 *
 * Scoped to the active account inside `InkInMomentHost`, so Undo remains available for 30 s even when navigating
 * within the same account and clears cleanly on sign-out or account switch.
 */
internal class LiveMomentSnackbarController {
    private var nextSequence by mutableStateOf(0L)
    var current by mutableStateOf<LiveMomentSnackbarEntry?>(null)
        private set

    fun showShared(momentId: String, circleNames: List<String>, undoKind: LiveUndoKind) {
        nextSequence += 1
        current = LiveMomentSnackbarEntry(
            sequence = nextSequence,
            momentId = momentId,
            circleNames = circleNames,
            undoKind = undoKind,
            undone = false,
        )
    }

    fun markUndone(sequence: Long, undoKind: LiveUndoKind) {
        if (current?.sequence != sequence) return
        nextSequence += 1
        current = LiveMomentSnackbarEntry(
            sequence = nextSequence,
            momentId = null,
            circleNames = emptyList(),
            undoKind = undoKind,
            undone = true,
        )
    }

    fun dismiss(sequence: Long) {
        if (current?.sequence == sequence) current = null
    }

    companion object {
        const val UNDO_WINDOW_MS: Long = 30_000L
        const val UNDONE_NOTICE_MS: Long = 4_000L
    }
}

/** Never invent a recipient from stale local consent when the server reports none. */
internal fun liveMomentSharedMessage(circleNames: List<String>, strings: io.tripventory.compose.UiStrings): String =
    if (circleNames.isEmpty()) strings.text(UiTextLiveCapture.MOMENT_SAVED)
    else strings.text(UiTextLiveCapture.SHARED_WITH, circleNames.joinToString(", "))

internal val LocalLiveMomentSnackbar = staticCompositionLocalOf<LiveMomentSnackbarController?> { null }

@Composable
internal fun LiveMomentSnackbarOverlay(
    controller: LiveMomentSnackbarController,
    api: TravelDataApi,
    dockHeight: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val entry = controller.current ?: return
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale
    var undoing by androidx.compose.runtime.remember(entry.sequence) { mutableStateOf(false) }
    var undoError by androidx.compose.runtime.remember(entry.sequence) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry.sequence, entry.undone) {
        delay(if (entry.undone) LiveMomentSnackbarController.UNDONE_NOTICE_MS else LiveMomentSnackbarController.UNDO_WINDOW_MS)
        controller.dismiss(entry.sequence)
    }

    val message = if (entry.undone) {
        strings.text(if (entry.undoKind == LiveUndoKind.PLACE) UiTextLiveCapture.UNDONE_PLACE else UiTextLiveCapture.UNDONE_FLIGHT)
    } else {
        liveMomentSharedMessage(entry.circleNames, strings)
    }

    val messageContent: @Composable (Modifier) -> Unit = { contentModifier ->
        Row(
            modifier = contentModifier,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveBeaconDot(if (entry.undone) MaterialTheme.colorScheme.primary else TripventorySemanticColors.success)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag(if (entry.undone) "live-moment-undone" else "live-moment-shared-text"),
            )
        }
    }

    val momentId = entry.momentId
    val undoAction: (@Composable (Modifier) -> Unit)? = if (!entry.undone && momentId != null) {
        { buttonModifier ->
            TextButton(
                enabled = !undoing,
                onClick = {
                    if (undoing) return@TextButton
                    focus.clearFocus(force = true)
                    undoing = true
                    undoError = null
                    scope.launch {
                        cancellableRunCatching { api.undoLiveMoment(momentId) }
                            .onSuccess { controller.markUndone(entry.sequence, entry.undoKind) }
                            .onFailure {
                                undoError = strings.text(UiTextLiveCapture.UNDO_FAILED)
                                undoing = false
                            }
                    }
                },
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = buttonModifier.heightIn(min = 48.dp).testTag("live-moment-undo"),
            ) {
                Text(
                    text = strings.text(UiTextLiveCapture.UNDO),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    } else null

    Popup(
        alignment = Alignment.BottomCenter,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        Surface(
            modifier = modifier
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 16.dp + dockHeight)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag("live-moment-snackbar")
                .semantics { liveRegion = LiveRegionMode.Polite },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            tonalElevation = 4.dp,
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (fontScale > 1.5f && undoAction != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        messageContent(Modifier.fillMaxWidth())
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            undoAction(Modifier)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        messageContent(Modifier.weight(1f))
                        undoAction?.invoke(Modifier)
                    }
                }
                undoError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("live-moment-undo-error"),
                    )
                }
            }
        }
    }
}
