package io.tripventory.compose.explore

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal interface ExploreWebSearchEditor {
    @Composable
    operator fun invoke(state: TextFieldState, label: String, testTag: String, modifier: Modifier)
}

internal val LocalExploreWebSearchEditor = staticCompositionLocalOf<ExploreWebSearchEditor?> { null }

@Composable
internal fun ExploreSingleLineSearchField(
    state: TextFieldState,
    label: String,
    testTag: String,
    webEditorVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val webSearchEditor = LocalExploreWebSearchEditor.current
    when {
        webSearchEditor == null -> BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = modifier.semantics { contentDescription = label }.testTag(testTag),
        )
        webEditorVisible -> webSearchEditor(state, label, testTag, modifier.height(28.dp))
        // HTML interop paints above the canvas. A hidden editor should not intercept modal input.
        state.text.isNotEmpty() -> Text(
            state.text.toString(),
            modifier = modifier,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
