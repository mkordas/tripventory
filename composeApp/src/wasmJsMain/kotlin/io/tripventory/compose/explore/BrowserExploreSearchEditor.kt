package io.tripventory.compose.explore

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.HtmlElementView
import kotlinx.browser.document
import org.w3c.dom.HTMLInputElement

/**
 * The native input owns Web text selection and composition. It avoids Compose 1.13's backing
 * contenteditable applying an obsolete DOM selection during rapid replacement of selected text.
 */
internal object BrowserExploreSearchEditor : ExploreWebSearchEditor {
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    override fun invoke(state: TextFieldState, label: String, testTag: String, modifier: Modifier) {
        val currentState = rememberUpdatedState(state)
        val color = MaterialTheme.colorScheme.onSurface.cssHex()
        val cursor = MaterialTheme.colorScheme.primary.cssHex()
        val size = MaterialTheme.typography.bodyMedium.fontSize.value
        HtmlElementView(
            factory = {
                (document.createElement("input") as HTMLInputElement).apply {
                    id = testTag
                    type = "text"
                    autocomplete = "off"
                    setAttribute("enterkeyhint", "search")
                    setAttribute("spellcheck", "false")
                    style.setProperty("box-sizing", "border-box")
                    style.setProperty("width", "100%")
                    style.setProperty("height", "100%")
                    style.setProperty("background", "transparent")
                    style.setProperty("border", "0")
                    style.setProperty("padding", "0")
                    style.setProperty("font-family", "Inter, system-ui, sans-serif")
                    oninput = {
                        val target = currentState.value
                        val edited = value
                        if (target.text.toString() != edited) {
                            target.edit { replace(0, length, edited) }
                        }
                    }
                }
            },
            modifier = modifier,
            update = { input ->
                input.setAttribute("aria-label", label)
                input.style.setProperty("color", color)
                input.style.setProperty("caret-color", cursor)
                input.style.setProperty("font-size", "${size}px")
                // Assign only on an explicit app-side change (clear or initial restore).
                val text = currentState.value.text.toString()
                if (input.value != text) input.value = text
            },
            onRelease = { input ->
                input.oninput = null
                input.blur()
            },
        )
    }
}

private fun Color.cssHex(): String = "#" + toArgb().toUInt().toString(16).padStart(8, '0').takeLast(6)
