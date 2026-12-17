package io.tripventory.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Small Material-style vectors without an extended icon dependency. */
internal object QuickCaptureIcons {
    private fun icon(name: String, data: String) = ImageVector.Builder(
        name = "QuickCapture.$name", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f
    ).addPath(pathData = addPathNodes(data), fill = SolidColor(Color.Black)).build()

    val Sparkles by lazy { icon("Sparkles", "M11 5l2.4 5.6L19 13l-5.6 2.4L11 21l-2.4-5.6L3 13l5.6-2.4L11 5zM19 2l1.2 2.8L23 6l-2.8 1.2L19 10l-1.2-2.8L15 6l2.8-1.2L19 2zM5 2l.9 2.1L8 5l-2.1.9L5 8l-.9-2.1L2 5l2.1-.9L5 2z") }
    val Mic by lazy { icon("Mic", "M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zm5-3a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.93V21h2v-3.07A7 7 0 0 0 19 11h-2z") }
    val FileUpload by lazy { icon("FileUpload", "M6 2h8l6 6v14H4V2h2zm7 2v5h5l-5-5zM12 11l-5 5h3v4h4v-4h3l-5-5z") }
}
