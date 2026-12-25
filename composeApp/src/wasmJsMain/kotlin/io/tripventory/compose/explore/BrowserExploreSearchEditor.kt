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
    // Native interop disposal can lag a responsive composition change. Hide a
    // displaced input reversibly: a transient replacement may itself be released
    // before the still-mounted original leaves the composition.
    private class Editor(
        val input: HTMLInputElement,
        val state: () -> TextFieldState,
    )

    private val mounted = mutableMapOf<String, MutableList<Editor>>()
    private val owners = mutableMapOf<String, Editor>()

    private fun hide(input: HTMLInputElement) {
        input.removeAttribute("id")
        input.setAttribute("aria-hidden", "true")
        input.tabIndex = -1
        input.disabled = true
        input.style.setProperty("visibility", "hidden")
        input.style.setProperty("pointer-events", "none")
        input.blur()
    }

    private fun activate(testTag: String, editor: Editor) {
        owners[testTag]?.takeUnless { it === editor }?.let { hide(it.input) }
        owners[testTag] = editor
        editor.input.apply {
            id = testTag
            removeAttribute("aria-hidden")
            tabIndex = 0
            disabled = false
            style.removeProperty("visibility")
            style.removeProperty("pointer-events")
            val text = editor.state().text.toString()
            if (value != text) value = text
        }
    }

    private fun register(testTag: String, editor: Editor) {
        mounted.getOrPut(testTag) { mutableListOf() }.add(editor)
        activate(testTag, editor)
    }

    private fun release(testTag: String, input: HTMLInputElement) {
        val editors = mounted[testTag]
        val released = editors?.firstOrNull { it.input === input }
        if (released != null) editors?.remove(released)
        input.oninput = null
        hide(input)
        if (owners[testTag] === released && released != null) {
            owners.remove(testTag)
            // Never reactivate another logical/account editor sharing the DOM tag.
            // Only a surviving composition of this exact TextFieldState can own it.
            editors?.lastOrNull { it.state() === released.state() }?.let { activate(testTag, it) }
        }
        if (editors?.isEmpty() == true) mounted.remove(testTag)
    }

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
                        if (owners[testTag]?.input === this) {
                            val target = currentState.value
                            val edited = value
                            if (target.text.toString() != edited) {
                                target.edit { replace(0, length, edited) }
                            }
                        }
                    }
                    register(testTag, Editor(this) { currentState.value })
                }
            },
            modifier = modifier,
            update = { input ->
                // Keep a temporarily hidden input styled and labelled in case it
                // becomes the owner again after the transient view is released.
                input.setAttribute("aria-label", label)
                input.style.setProperty("color", color)
                input.style.setProperty("caret-color", cursor)
                input.style.setProperty("font-size", "${size}px")
                if (owners[testTag]?.input === input) {
                    // Assign only on an explicit app-side change (clear or initial restore).
                    val text = currentState.value.text.toString()
                    if (input.value != text) input.value = text
                }
            },
            onRelease = { input ->
                release(testTag, input)
            },
        )
    }
}

private fun Color.cssHex(): String = "#" + toArgb().toUInt().toString(16).padStart(8, '0').takeLast(6)
