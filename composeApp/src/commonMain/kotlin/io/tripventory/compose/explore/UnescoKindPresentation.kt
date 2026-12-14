package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.shared.explore.UnescoKind

internal fun unescoKind(raw: String?): UnescoKind? = UnescoKind.entries.firstOrNull { it.name == raw }

internal fun UnescoKind.labelKey(): String = when (this) {
    UnescoKind.CULTURAL -> UiTextWorld.UNESCO_CULTURAL
    UnescoKind.NATURAL -> UiTextWorld.UNESCO_NATURAL
    UnescoKind.MIXED -> UiTextWorld.UNESCO_MIXED
}

internal fun UnescoKind.emblem(): CollectibleCategory = when (this) {
    UnescoKind.CULTURAL -> CollectibleCategory.MONUMENT
    UnescoKind.NATURAL -> CollectibleCategory.NATIONAL_PARK
    UnescoKind.MIXED -> CollectibleCategory.LANDSCAPE
}

@Composable
internal fun UnescoKind.tint(): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    return when (this) {
        UnescoKind.CULTURAL -> if (dark) Color(0xFFE2B965) else Color(0xFF855B17)
        UnescoKind.NATURAL -> if (dark) Color(0xFF82D4A3) else Color(0xFF246D46)
        UnescoKind.MIXED -> if (dark) Color(0xFFC9AEFA) else Color(0xFF6944A1)
    }
}

@Composable
internal fun UnescoKindLabel(kind: UnescoKind, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        CollectibleEmblem(category = kind.emblem(), tint = kind.tint(), modifier = Modifier.size(16.dp))
        Text("UNESCO · ${strings.text(kind.labelKey())}", style = MaterialTheme.typography.labelMedium, color = kind.tint())
    }
}
