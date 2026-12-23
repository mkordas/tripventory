package io.tripventory.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

internal enum class HoldCopyFeedback { HoldHint, Copied, Failed }

internal const val HOLD_TO_COPY_HINT = "common.holdToCopyHint"

/** Short taps do not copy; keyboard and assistive actions don't require a timed gesture. */
@Composable
internal fun HoldToCopyCode(
    code: String,
    action: String,
    tag: String,
    sensitive: Boolean = false,
    reportFocusInTag: Boolean = false,
    content: @Composable (Modifier, HoldCopyFeedback?) -> Unit,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val sensitiveClipboard = if (sensitive) rememberSensitiveBookingClipboard() else null
    val scope = rememberCoroutineScope()
    var result by remember(code) { mutableStateOf<HoldCopyFeedback?>(null) }
    var busy by remember(code) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(code, result) {
        if (result == HoldCopyFeedback.HoldHint) {
            delay(3_000)
            if (result == HoldCopyFeedback.HoldHint) result = null
        }
    }
    val copy: () -> Unit = {
        if (!busy) {
            busy = true
            result = null
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    // A confirmed refusal is not an invitation to try another clipboard path.
                    val copied = sensitiveClipboard?.invoke(code) ?: platformCopyTextConfirmed(code)
                        ?: runCatching { clipboard.setText(AnnotatedString(code)); true }.getOrDefault(false)
                    result = if (copied) HoldCopyFeedback.Copied else HoldCopyFeedback.Failed
                } finally {
                    busy = false
                }
            }
        }
    }
    val currentCopy by rememberUpdatedState(copy)
    // Keep the modifier topology stable when focus changes: adding/removing a modifier
    // around the focus target can invalidate focus during the Web semantics update.
    // The ring and test tag must describe the same actual focus target.
    val focusColor = if (focused) MaterialTheme.colorScheme.primary else Color.Transparent
    content(
        Modifier.border(2.dp, focusColor, RoundedCornerShape(8.dp))
            .testTag(if (reportFocusInTag && focused) "$tag-focused" else tag)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Enter && event.key != Key.Spacebar) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyUp) currentCopy()
                true
            }
            .focusable()
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (busy) disabled()
                onClick(label = action) {
                    if (busy) false else {
                        currentCopy()
                        true
                    }
                }
            }
            .pointerInput(code) {
                val holdMillis = viewConfiguration.longPressTimeoutMillis
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed ||
                            (change.position - down.position).getDistance() > slop ||
                            change.position.x !in 0f..size.width.toFloat() ||
                            change.position.y !in 0f..size.height.toFloat()
                        ) break
                        if (!change.pressed) {
                            // Browser clipboard access needs the trusted release on touch.
                            if (change.uptimeMillis - down.uptimeMillis >= holdMillis) {
                                change.consume()
                                currentCopy()
                            } else if (!busy && result == null) {
                                result = HoldCopyFeedback.HoldHint
                            }
                            break
                        }
                    }
                }
            },
        result,
    )
}
