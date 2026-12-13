package io.tripventory.compose.motion.composition

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** Preview surface for a single seek position. Playback and editor controls belong to the caller. */
@Composable
internal fun MotionCompositionCanvas(
    renderer: MotionCompositionRenderer,
    frame: Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val transcript = remember(renderer, frame, reducedMotion) {
        renderer.transcriptAt(frame, reducedMotion).joinToString("\n") { it.text }
    }
    Canvas(modifier.semantics {
        if (transcript.isNotBlank()) contentDescription = transcript
    }) {
        renderer.draw(this, frame, reducedMotion)
    }
}
