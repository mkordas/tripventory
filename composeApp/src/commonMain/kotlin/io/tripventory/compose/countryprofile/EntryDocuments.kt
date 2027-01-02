package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.countryprofile.EntryOutcome
import kotlinx.coroutines.launch

@Composable
internal fun EntryDocuments(outcome: EntryOutcome, availableWidth: Dp) {
    val unknown = outcome == EntryOutcome.UNKNOWN || outcome == EntryOutcome.UNSUPPORTED_CITIZENSHIP
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag("cp-entry-documents")) {
        DocumentRow(outcome, unknown, availableWidth)
        if (unknown) Text("?", style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun DocumentRow(outcome: EntryOutcome, unknown: Boolean, availableWidth: Dp) {
    val colors = MaterialTheme.colorScheme
    val id = outcome == EntryOutcome.ID_ONLY_OR_PASSPORT
    // Avoid subcomposition here: this artwork is measured by an intrinsic-height tile row.
    // The parent supplies its real content width before the intrinsic pass.
    val stackStamp = availableWidth < 130.dp || LocalDensity.current.fontScale > 1.3f
    Box(Modifier.alpha(if (unknown) .55f else 1f)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (id || unknown) {
                    Canvas(Modifier.size(32.dp, 23.dp).testTag("cp-entry-document-id")) {
                        val ink = colors.surfaceContainer
                        drawRoundRect(colors.secondary, cornerRadius = CornerRadius(4.dp.toPx()))
                        drawCircle(ink, size.height * .14f, Offset(size.width * .28f, size.height * .4f))
                        drawArc(ink, 180f, 180f, true, Offset(size.width*.10f,size.height*.59f), Size(size.width*.36f,size.height*.34f))
                        for (y in listOf(.35f,.54f,.73f)) drawLine(ink, Offset(size.width*.54f,size.height*y),
                            Offset(size.width*.85f,size.height*y), 1.5.dp.toPx())
                    }
                    if (id) Text("/", color = colors.onSurfaceVariant)
                }
                Canvas(Modifier.size(27.dp, 36.dp).testTag("cp-entry-document-passport")) {
                    val ink = colors.onPrimary
                    val line = 1.3.dp.toPx()
                    drawRoundRect(colors.primary, cornerRadius = CornerRadius(3.dp.toPx()))
                    val globe = Offset(center.x, 15.dp.toPx())
                    drawCircle(ink, 8.dp.toPx(), globe, style = Stroke(line))
                    drawOval(ink, globe - Offset(3.5.dp.toPx(), 8.dp.toPx()), Size(7.dp.toPx(), 16.dp.toPx()), style = Stroke(line))
                    drawLine(ink, Offset(6.dp.toPx(), globe.y), Offset(21.dp.toPx(), globe.y), line)
                    drawLine(ink, Offset(8.dp.toPx(), 29.dp.toPx()), Offset(19.dp.toPx(), 29.dp.toPx()), 2.dp.toPx())
                }
                if (!stackStamp) EntryStamp(outcome, tilted = true)
            }
            if (stackStamp) EntryStamp(outcome, tilted = false)
        }
    }
}

@Composable
private fun EntryStamp(outcome: EntryOutcome, tilted: Boolean) {
    val colors = MaterialTheme.colorScheme
    when (outcome) {
        EntryOutcome.ID_ONLY_OR_PASSPORT, EntryOutcome.PASSPORT_VISA_FREE -> Unit
        EntryOutcome.PASSPORT_ETA -> Text("+ eTA", style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("cp-entry-document-stamp"))
        EntryOutcome.RESTRICTED_OR_SPECIAL_PERMIT -> Text("!", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("cp-entry-document-stamp"))
        EntryOutcome.VISA_ON_ARRIVAL, EntryOutcome.EMBASSY_VISA_REQUIRED, EntryOutcome.PASSPORT_E_VISA,
        EntryOutcome.UNKNOWN, EntryOutcome.UNSUPPORTED_CITIZENSHIP -> Text(
            "VISA",
            modifier = Modifier.testTag("cp-entry-document-stamp").then(if (tilted) Modifier.rotate(-10f) else Modifier).border(1.5.dp, colors.tertiary, RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 2.dp),
            color = colors.tertiary, style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun PassportPicker(
    directory: TravellerDirectory,
    passports: List<String>,
    onSave: suspend (String) -> Unit,
    onClose: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<HomeChoice?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { requester.bringIntoView() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester).testTag("cp-passport-picker")) {
        Text(strings.text("cp.entry.change"), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(query, { query = it; selected = null; failed = false }, singleLine = true, enabled = !saving,
            label = { Text(strings.text("cp.guide.search")) },
            modifier = Modifier.fillMaxWidth().testTag("cp-passport-search"))
        val full = passports.size >= 5
        if (full) Text(strings.text("cp.entry.limit"), style = MaterialTheme.typography.bodySmall)
        val options = directory.countries.filter {
            (!full || it.iso in passports) && it.iso.length == 2 && (it.iso.contains(query.trim(), true) || it.countryNames.any { name -> name.contains(query.trim(), true) })
        }.distinctBy { it.iso }
        val choice = selected
        if (choice == null) {
            LazyColumn(Modifier.heightIn(max = 212.dp)) {
                items(options, key = { it.iso }) { country ->
                    Text("${country.name} · ${country.iso}", Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag("cp-passport-${country.iso}").clickable {
                            focus.clearFocus(force = true)
                            selected = country
                        }.padding(vertical = 12.dp))
                }
            }
        } else {
            Text("${choice.name} · ${choice.iso}", style = MaterialTheme.typography.titleMedium)
            if (failed) Text(strings.text("cp.guide.failed"), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("cp-passport-error"))
            Button(enabled = !saving, modifier = Modifier.testTag("cp-passport-save"), onClick = {
                focus.clearFocus(force = true)
                saving = true
                scope.launch {
                    cancellableRunCatching { onSave(choice.iso) }
                        .onSuccess { onClose() }
                        .onFailure { failed = true }
                    saving = false
                }
            }) { Text(strings.text(UiTextCountryProfile.SETTINGS_SAVE)) }
        }
        TextButton(enabled = !saving, onClick = {
            focus.clearFocus(force = true)
            onClose()
        }) { Text(strings.text("common.cancel")) }
    }
}
