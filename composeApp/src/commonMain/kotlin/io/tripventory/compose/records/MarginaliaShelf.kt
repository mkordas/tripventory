package io.tripventory.compose.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.encodePng
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.wrapped.WrappedPreview
import io.tripventory.compose.wrapped.renderWrappedBitmap
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.resources.Utf8Properties

private sealed interface MarginaliaLoad {
    data object Loading : MarginaliaLoad
    data object Failed : MarginaliaLoad
    /** This client has no private projection reader. */
    data object Unsupported : MarginaliaLoad
    data class Ready(val summary: MarginaliaSummaryDto) : MarginaliaLoad
}

internal class MarginaliaShelfState {
    internal var availability by mutableStateOf<MarginaliaAvailability?>(null)
    internal var loading by mutableStateOf(false)
    internal var failed by mutableStateOf(false)
    internal var notes by mutableStateOf<List<MarginNoteUi>>(emptyList())
    internal var expanded by mutableStateOf(false)
    internal var sharing by mutableStateOf<MarginNoteUi?>(null)
    internal var attempt by mutableIntStateOf(0)
    internal val visible: Boolean get() = loading || failed || availability != null
}

/**
 * Reads the private typed projection (TV-411) once the shelf is wanted. Nothing is cached on disk, and the state is
 * dropped with the account, so one account never sees another account's notes.
 */
@Composable
internal fun rememberMarginaliaShelf(
    api: TravelDataApi?,
    accountKey: Any?,
    refreshKey: Any?,
    enabled: Boolean,
    strings: UiStrings,
): MarginaliaShelfState {
    val state = remember(api, accountKey) { MarginaliaShelfState() }
    var load by remember(api, accountKey) { mutableStateOf<MarginaliaLoad?>(null) }
    var templates by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }
    val language = strings.language.code
    LaunchedEffect(api, accountKey, refreshKey, enabled, state.attempt) {
        if (!enabled || api == null) return@LaunchedEffect
        if (load !is MarginaliaLoad.Ready) load = MarginaliaLoad.Loading
        load = cancellableRunCatching { api.marginalia() }.fold(
            { it?.let(MarginaliaLoad::Ready) ?: MarginaliaLoad.Unsupported },
            // A failed refresh drops the old notes: corrected or deleted evidence must not linger.
            { MarginaliaLoad.Failed },
        )
    }
    LaunchedEffect(language, enabled) {
        if (!enabled || templates?.first == language) return@LaunchedEffect
        templates = cancellableRunCatching {
            language to Utf8Properties.parseStrict(
                readBundledResourceBytes("files/catalogue/marginalia-i18n/$language.properties").decodeToString(),
            )
        }.getOrNull()
    }
    val current = load
    val pack = templates?.takeIf { it.first == language }?.second
    val notes = remember(current, pack, strings) {
        if (current is MarginaliaLoad.Ready && pack != null) {
            marginNotes(current.summary.facts.map { it.toFact() }, pack, strings)
        } else emptyList()
    }
    state.notes = notes
    state.failed = current == MarginaliaLoad.Failed
    state.loading = current == MarginaliaLoad.Loading || (current is MarginaliaLoad.Ready && pack == null)
    state.availability = (current as? MarginaliaLoad.Ready)?.summary?.availability?.takeIf { pack != null }
    if (state.sharing != null && notes.none { it == state.sharing }) state.sharing = null
    return state
}

/** The margin-note shelf under the personal records: a heading, then one lazy item per note. */
internal fun LazyListScope.marginaliaShelf(state: MarginaliaShelfState, strings: UiStrings, onOpen: (AppRoute) -> Unit) {
    if (!state.visible) return
    item(key = "marginalia-heading") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("marginalia-shelf"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                strings.text(UiTextMarginalia.TITLE), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() },
            )
            Text(
                strings.text(UiTextMarginalia.INTRO), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val message = when {
                state.failed -> UiTextMarginalia.FAILED
                state.availability == MarginaliaAvailability.UNAVAILABLE -> UiTextMarginalia.UNAVAILABLE
                state.availability != null && state.notes.isEmpty() -> UiTextMarginalia.EMPTY
                else -> null
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let {
                Text(
                    strings.text(it), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp).testTag("marginalia-message").semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (state.failed) {
                OutlinedButton(onClick = { state.attempt++ }, modifier = Modifier.testTag("marginalia-retry")) {
                    Text(strings.text(UiTextMarginalia.RETRY))
                }
            }
        }
    }
    // A long history has dozens of notes; the first few keep the airport tools below within reach.
    items(if (state.expanded) state.notes else state.notes.take(COLLAPSED_NOTES), key = { "marginalia-${it.id}" }) { note ->
        MarginNoteRow(note, strings, onOpen) { state.sharing = note }
    }
    if (state.notes.size > COLLAPSED_NOTES) item(key = "marginalia-more") {
        OutlinedButton(
            onClick = { state.expanded = !state.expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("marginalia-more"),
        ) {
            Text(
                if (state.expanded) strings.text(UiTextMarginalia.SHOW_FEWER)
                else strings.text(UiTextMarginalia.SHOW_ALL, state.notes.size),
            )
        }
    }
}

private const val COLLAPSED_NOTES = 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarginNoteRow(note: MarginNoteUi, strings: UiStrings, onOpen: (AppRoute) -> Unit, onShare: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("marginalia-note-${note.id}"),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            note.hero?.let {
                Text(
                    it, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            // A note without a value leads with its sentence.
            Text(note.sentence, style = if (note.hero == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
            note.caveats.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                note.evidence?.let { evidence ->
                    TextButton(
                        onClick = { onOpen(marginRoute(evidence)) },
                        // The link lines up with the sentence above it.
                        contentPadding = PaddingValues(end = 12.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("marginalia-evidence-${note.id}"),
                    ) { Text(strings.text(evidenceLabel(evidence.kind)), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                TextButton(
                    onClick = onShare,
                    // No inner padding, so it stays on the card's edge when it wraps under the link.
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("marginalia-share-${note.id}"),
                ) {
                    Text(strings.text(UiTextMarginalia.SHARE))
                }
            }
        }
    }
}

/** Preview and export draw the same layout from the same redacted model; nothing leaves the device until the user sends the file. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarginaliaShareDialog(state: MarginaliaShelfState, strings: UiStrings) {
    val note = state.sharing ?: return
    val fonts = collectorFontFamily()
    val measurer = rememberTextMeasurer()
    val saveFile = rememberSaveBinaryFile()
    var format by remember { mutableStateOf(WrappedFormat.PORTRAIT_4_5) }
    var hideDates by remember(note.id) { mutableStateOf(true) }
    var numbersOnly by remember(note.id) { mutableStateOf(false) }
    var message by remember(note.id, format, hideDates, numbersOnly) { mutableStateOf<String?>(null) }
    val block = shareBlock(note.fact, hideDates, numbersOnly)
    val model = remember(note, strings) { note.toRenderModel(strings) }
    fun save(share: Boolean) {
        if (block != null) return
        val name = "tripventory-marginalia-${format.widthPx}x${format.heightPx}.png"
        val bytes = encodePng(renderWrappedBitmap(model, format, measurer, fonts))
        val ok = bytes != null && saveFile(name, "image/png", bytes, share)
        message = if (ok) strings.text(UiTextWrapped.SAVED, name) else strings.text(UiTextWrapped.SAVE_FAILED)
    }
    Dialog(onDismissRequest = { state.sharing = null }) {
        Surface(
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.widthIn(max = 420.dp).testTag("marginalia-share-dialog"),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(strings.text(UiTextMarginalia.SHARE_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WrappedFormat.entries.forEach {
                        FilterChip(
                            selected = format == it, onClick = { format = it },
                            label = { Text(if (it == WrappedFormat.STORY_9_16) "9:16" else "4:5") },
                            modifier = Modifier.testTag("marginalia-format-${it.widthPx}x${it.heightPx}"),
                        )
                    }
                    FilterChip(
                        selected = hideDates, onClick = { hideDates = !hideDates },
                        label = { Text(strings.text(UiTextWrapped.HIDE_DATES)) }, modifier = Modifier.testTag("marginalia-hide-dates"),
                    )
                    FilterChip(
                        selected = numbersOnly, onClick = { numbersOnly = !numbersOnly },
                        label = { Text(strings.text(UiTextWrapped.FIGURES_ONLY)) }, modifier = Modifier.testTag("marginalia-numbers-only"),
                    )
                }
                if (block == null) {
                    // A 9:16 preview is kept narrower so the actions stay close to it.
                    val previewWidth = if (format == WrappedFormat.STORY_9_16) 232.dp else 300.dp
                    WrappedPreview(model, format, fonts, Modifier.widthIn(max = previewWidth).fillMaxWidth().testTag("marginalia-preview"))
                } else {
                    Text(
                        strings.text(if (block == ShareBlock.DATES) UiTextMarginalia.BLOCKED_DATES else UiTextMarginalia.BLOCKED_NAMES),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("marginalia-blocked").semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { save(true) }, enabled = block == null, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("marginalia-export-share")) {
                        Text(strings.text(UiTextWrapped.SHARE))
                    }
                    OutlinedButton(onClick = { save(false) }, enabled = block == null, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("marginalia-export-save")) {
                        Text(strings.text(UiTextWrapped.SAVE))
                    }
                }
                TextButton(onClick = { state.sharing = null }, modifier = Modifier.heightIn(min = 48.dp).testTag("marginalia-close")) {
                    Text(strings.text(UiTextMarginalia.CLOSE))
                }
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("marginalia-export-message").semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}
