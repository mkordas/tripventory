package io.tripventory.compose.imports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*

@Composable
internal fun FlightImportBack(strings: UiStrings, onBack: () -> Unit) {
    TextButton(onClick = onBack, modifier = Modifier.testTag("flight-import-back")) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
        Text(strings.text(UiTextWorld.EXPLORE_BACK_TO_FLIGHTS), Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImportSources(active: FlightImportSourceTab, enabled: Boolean, select: (FlightImportSourceTab) -> Unit) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val showIcons = maxWidth >= 500.dp
        Column {
            Text(strings.text(UiTextQuickCapture.IMPORT_FLIGHTS), style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold)
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (tab in FlightImportSourceTab.entries) {
                    val (image, label) = when (tab) {
                        FlightImportSourceTab.CSV -> QuickCaptureIcons.FileUpload to UiTextImportCleanup.IMPORT_TAB_CSV
                        FlightImportSourceTab.ICS -> StatIcons.CalendarMonth to UiTextImportCleanup.IMPORT_TAB_ICS
                    }
                    val selected = tab == active
                    val tint = if (selected) colors.primary else colors.onSurfaceVariant
                    Column(Modifier.width(IntrinsicSize.Max).testTag("flight-import-tab-${tab.name.lowercase()}")
                        .selectable(selected, enabled = enabled, role = Role.Tab, onClick = { select(tab) })) {
                        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (showIcons) Icon(image, null, Modifier.size(18.dp), tint)
                            Text(strings.text(label), color = tint, style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(Modifier.fillMaxWidth().height(3.dp).background(if (selected) tint else Color.Transparent))
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

@Composable
internal fun ImportFileBanner(csv: Boolean, pick: () -> Unit, enabled: Boolean) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
        .background(Brush.horizontalGradient(listOf(colors.primaryContainer, lerp(colors.primaryContainer, colors.primary, .34f))))) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val wide = maxWidth >= 600.dp * scale
        val showPhoneArt = !wide && maxWidth >= 340.dp * scale
        val artWidth = if (wide) maxWidth * .42f else 112.dp
        if (wide) Box(Modifier.width(artWidth).height(190.dp).align(Alignment.BottomEnd)) {
            FlightSky()
        }
        val uploadButton: @Composable (Modifier) -> Unit = { buttonModifier ->
            Button(pick, buttonModifier.heightIn(min = 48.dp).testTag("flight-import-pick-file"), enabled = enabled,
                shape = MaterialTheme.shapes.small, colors = ButtonDefaults.buttonColors(containerColor = colors.onPrimaryContainer)) {
                Icon(QuickCaptureIcons.FileUpload, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(strings.text(UiTextImportCleanup.IMPORT_CHOOSE_FILE))
            }
        }
        Column(
            Modifier.fillMaxWidth(if (wide) .6f else 1f)
                .padding(top = if (wide) 28.dp else 20.dp, bottom = if (wide) 28.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val textPadding = Modifier.padding(horizontal = if (wide) 28.dp else 20.dp)
            Text(strings.text(if (csv) UiTextImportCleanup.UPLOAD_CSV else UiTextImportCleanup.UPLOAD_ICS),
                modifier = textPadding,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(strings.text(if (csv) UiTextImportCleanup.IMPORT_CSV_FORMATS else UiTextImportCleanup.IMPORT_ICS_HINT),
                modifier = textPadding,
                style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
            if (wide) {
                uploadButton(textPadding.padding(top = 8.dp))
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    uploadButton(Modifier.weight(1f, fill = false).padding(top = 8.dp, bottom = 20.dp, end = if (showPhoneArt) 12.dp else 20.dp))
                    if (showPhoneArt) {
                        Box(Modifier.width(artWidth).height(68.dp)) {
                            FlightSky()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.FlightSky() {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.matchParentSize()) {
        scale(size.width / 400f, size.height / 190f, Offset.Zero) {
            val sun = Offset(319f, 132f)
            drawCircle(Brush.radialGradient(listOf(colors.tertiary.copy(alpha = .32f), Color.Transparent), sun, 94f), 94f, sun)
            drawCircle(colors.onTertiaryContainer, 39f, sun)
            fun ridge(color: Color, vararg points: Pair<Int, Int>) {
                drawPath(Path().apply {
                    moveTo(0f, 190f)
                    points.forEach { (x, y) -> lineTo(x.toFloat(), y.toFloat()) }
                    lineTo(400f, 190f)
                    close()
                }, color)
            }
            ridge(lerp(colors.primaryContainer, colors.primary, .65f), 102 to 136, 129 to 144, 209 to 99, 281 to 144, 349 to 125, 400 to 141)
            ridge(lerp(colors.primaryContainer, colors.primary, .25f), 96 to 151, 181 to 171, 223 to 142, 245 to 147, 292 to 121, 400 to 161)
            ridge(colors.primaryContainer, 120 to 174, 178 to 148, 248 to 177, 307 to 153, 324 to 155, 400 to 111)
            ridge(colors.surfaceContainer, 182 to 190, 297 to 169, 331 to 171, 400 to 149)
            val origin = Offset(38f, 126f)
            drawCircle(colors.primary, 9f, origin, style = Stroke(1.5f))
            drawCircle(colors.onSurface, 4f, origin)
            drawPath(Path().apply {
                moveTo(50f, 117f)
                cubicTo(152f, 25f, 175f, 98f, 254f, 54f)
            }, colors.onPrimaryContainer, style = Stroke(2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))))
        }
    }
    BoxWithConstraints(Modifier.matchParentSize()) {
        Icon(TripventoryIcons.Flight, null, Modifier.offset(maxWidth * .64f, maxHeight * .05f)
            .size(maxHeight * .29f).rotate(58f), tint = colors.onSurface)
    }
}

@Composable
internal fun ImportPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large)
        .padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun ImportHeading(icon: ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun ImportMethods(paste: @Composable () -> Unit, route: @Composable () -> Unit) {
    // Keep form and recovery state alive when the same panels move between row and column.
    val currentPaste by rememberUpdatedState(paste)
    val currentRoute by rememberUpdatedState(route)
    val pastePanel = remember { movableContentOf<Modifier> { modifier -> ImportPanel(modifier) { currentPaste() } } }
    val routePanel = remember { movableContentOf<Modifier> { modifier -> ImportPanel(modifier) { currentRoute() } } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 720.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (wide) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                pastePanel(Modifier.weight(1f).fillMaxHeight())
                routePanel(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                pastePanel(Modifier.fillMaxWidth())
                routePanel(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun CsvFormatHelp() {
    var expanded by remember { mutableStateOf(false) }
    val strings = LocalUiStrings.current
    TextButton({ expanded = !expanded }, Modifier.heightIn(min = 48.dp).testTag("flight-csv-format")) {
        Text(strings.text(UiTextImportCleanup.CSV_COLUMNS))
        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
    }
    if (expanded) Text(strings.text(UiTextAviation.CSV_REQUIRED), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
