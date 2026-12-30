package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.globe.isoFlagEmoji
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import org.jetbrains.compose.resources.Font

// Compose Web initially returns a system font while reading the bundled subset.
// Wait for the local face before shaping flags to avoid a remote emoji fallback.
internal val LocalPlaceFlagFont = staticCompositionLocalOf<@Composable () -> androidx.compose.ui.text.font.Font?> {
    { Font(Res.font.atlas_flags) }
}

@Composable
internal fun placeFlagFamily(): FontFamily? {
    val font = LocalPlaceFlagFont.current()
    return remember(font) { font?.let { FontFamily(it) } }
}

@Composable
internal fun PlaceFlags(codes: List<String>, country: String, family: FontFamily?) {
    if (codes.isEmpty()) return
    Row(Modifier.clearAndSetSemantics { contentDescription = country },
        verticalAlignment = Alignment.CenterVertically) {
        for (code in codes.take(2)) {
            val flag = isoFlagEmoji(code)
            if (flag != null && family != null) {
                Text(flag, Modifier.widthIn(min = 20.dp), fontFamily = family, fontSize = 15.sp, maxLines = 1)
            } else {
                Text(code, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (codes.size > 2) Text("+${codes.size - 2}", style = MaterialTheme.typography.labelSmall)
    }
}
