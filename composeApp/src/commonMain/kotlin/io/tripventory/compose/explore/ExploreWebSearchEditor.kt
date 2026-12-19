package io.tripventory.compose.explore

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

internal interface ExploreWebSearchEditor {
    @Composable
    operator fun invoke(state: TextFieldState, label: String, modifier: Modifier)
}

internal val LocalExploreWebSearchEditor = staticCompositionLocalOf<ExploreWebSearchEditor?> { null }
