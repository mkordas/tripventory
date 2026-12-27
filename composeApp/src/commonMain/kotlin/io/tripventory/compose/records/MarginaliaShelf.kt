package io.tripventory.compose.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

internal const val MARGINALIA_SCOPE = "marginalia"
internal val marginaliaSourceScopes = listOf(
    OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE,
    OfflineReadCache.KEY_COUNTRIES_PROGRESS, OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_VISIT_TIMELINE,
    OfflineReadCache.KEY_ROAD_TRIPS,
)

/** One presentation lifetime. The callback also fences direct events before Compose has recomposed. */
internal class MarginaliaShelfState(
    private val cache: OfflineReadCache,
    private val sourceStamp: PrivateReadRevocations,
    private val liveSource: () -> Boolean,
    internal val enabled: Boolean,
    internal val retry: () -> Unit,
) {
    private var retired = false
    internal var ownStamp: PrivateReadRevocations? = null
    internal var availability by mutableStateOf<MarginaliaAvailability?>(null)
    internal var loading by mutableStateOf(false)
    internal var failed by mutableStateOf(false)
    internal var notes by mutableStateOf<List<MarginNoteUi>>(emptyList())
    internal var expanded by mutableStateOf(false)
    internal var sharing by mutableStateOf<MarginNoteUi?>(null)
    internal val visible: Boolean get() = enabled && (loading || failed || availability != null)

    internal fun sourceCurrent(): Boolean =
        !retired && enabled && liveSource() && !OfflineMode.disconnected.value &&
            cache.privateFlightHistoryStorageAvailable && !briefingHistoryWasDenied(cache) &&
            marginaliaSourceScopes.all { key ->
                !cache.privateReadDenied(key) && sourceStamp.currentFor(cache.privateReadRevocations.value, key)
            }

    internal fun authorized(): Boolean = sourceCurrent() && !cache.privateReadDenied(MARGINALIA_SCOPE) &&
        ownStamp?.currentFor(cache.privateReadRevocations.value, MARGINALIA_SCOPE) == true

    internal fun canUse(note: MarginNoteUi): Boolean = authorized() && notes.any { it === note }

    internal fun canShare(note: MarginNoteUi): Boolean = sharing === note && canUse(note)

    internal fun retire() {
        retired = true
        ownStamp = null
        notes = emptyList()
        sharing = null
        availability = null
    }
}

/** Only an authorized, current read may publish a note. No private projection is persisted. */
@Composable
internal fun rememberMarginaliaShelf(
    api: TravelDataApi?,
    accountKey: String,
    cache: OfflineReadCache,
    refreshKey: Any?,
    liveSource: () -> Boolean,
    enabled: Boolean,
    strings: UiStrings,
): MarginaliaShelfState {
    val frame = privateHistoryFrame(cache, marginaliaSourceScopes)
    val observedOwnDenials by cache.privateReadDenials.collectAsState()
    val observedOwnRevocations by cache.privateReadRevocations.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    var retry by remember(api, accountKey, cache) { mutableIntStateOf(0) }
    val language = strings.language.code
    val state = remember(api, accountKey, cache, refreshKey, enabled, frame.key, frame.denied, disconnected, retry, language) {
        MarginaliaShelfState(cache, cache.privateReadRevocations.value, liveSource, enabled) { retry++ }
    }
    DisposableEffect(state) { onDispose { state.retire() } }
    var load by remember(state) { mutableStateOf<MarginaliaLoad?>(null) }
    var templates by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }
    LaunchedEffect(state) {
        if (!state.enabled || api == null || !state.sourceCurrent()) return@LaunchedEffect
        load = MarginaliaLoad.Loading
        val attempt = cache.beginPrivateRead(MARGINALIA_SCOPE)
        val result = cancellableRunCatching { api.marginaliaForAccount(accountKey) }
        currentCoroutineContext().ensureActive()
        if (!state.sourceCurrent() || !cache.currentPrivateRead(MARGINALIA_SCOPE, attempt)) return@LaunchedEffect
        val summary = result.getOrNull()
        if (result.isSuccess && summary != null) {
            if (!cache.resolvePrivateRead(MARGINALIA_SCOPE, attempt, true)) {
                if (state.sourceCurrent()) load = MarginaliaLoad.Failed
                return@LaunchedEffect
            }
            currentCoroutineContext().ensureActive()
            if (!state.sourceCurrent() || !cache.currentPrivateRead(MARGINALIA_SCOPE, attempt) ||
                cache.privateReadDenied(MARGINALIA_SCOPE)) return@LaunchedEffect
            state.ownStamp = cache.privateReadRevocations.value
            load = MarginaliaLoad.Ready(summary)
        } else {
            if (isAuthoritativeDenial(result.exceptionOrNull())) cache.resolvePrivateRead(MARGINALIA_SCOPE, attempt, false)
            load = if (result.isSuccess) MarginaliaLoad.Unsupported else MarginaliaLoad.Failed
        }
    }
    LaunchedEffect(language, enabled, disconnected) {
        if (!enabled || disconnected || templates?.first == language) return@LaunchedEffect
        templates = cancellableRunCatching {
            language to Utf8Properties.parseStrict(
                readBundledResourceBytes("files/catalogue/marginalia-i18n/$language.properties").decodeToString(),
            )
        }.getOrNull()
    }
    // Observe the separate GET's denial, but never key its own refetch on that
    // denial: one 403 must not start an automatic request loop.
    val authorized = MARGINALIA_SCOPE !in observedOwnDenials &&
        state.ownStamp?.currentFor(observedOwnRevocations, MARGINALIA_SCOPE) == true && state.authorized()
    val current = load.takeUnless { it is MarginaliaLoad.Ready && !authorized }
    val pack = templates?.takeIf { it.first == language }?.second
    val notes = remember(current, pack, strings) {
        if (current is MarginaliaLoad.Ready && pack != null) {
            marginNotes(current.summary.facts.map { it.toFact() }, pack, strings)
        } else emptyList()
    }
    state.notes = notes
    state.failed = state.sourceCurrent() && (load == MarginaliaLoad.Failed ||
        (load is MarginaliaLoad.Ready && !authorized))
    state.loading = state.sourceCurrent() && (load == null && api != null ||
        load == MarginaliaLoad.Loading || (current is MarginaliaLoad.Ready && pack == null))
    state.availability = if (enabled && !state.sourceCurrent()) MarginaliaAvailability.UNAVAILABLE
        else (current as? MarginaliaLoad.Ready)?.summary?.availability?.takeIf { pack != null }
    if (state.sharing?.let { !state.canUse(it) } == true) state.sharing = null
    return state
}

/** The margin-note shelf under personal records: bounded lazy pairs adapt to the actual content width. */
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
                OutlinedButton(onClick = { if (state.sourceCurrent()) state.retry() }, modifier = Modifier.testTag("marginalia-retry")) {
                    Text(strings.text(UiTextMarginalia.RETRY))
                }
            }
        }
    }
    // A long history has dozens of notes; the first few keep the airport tools below within reach.
    val visible = if (state.expanded) state.notes else state.notes.take(COLLAPSED_NOTES)
    items(visible.chunked(2), key = { "marginalia-pair-${it.first().id}" }) { pair ->
        MarginNotePair(pair, strings,
            onOpen = { note, route -> if (state.canUse(note)) onOpen(route) },
            onShare = { note -> if (state.canUse(note)) state.sharing = note })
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

@Composable
internal fun MarginNotePair(
    notes: List<MarginNoteUi>, strings: UiStrings,
    onOpen: (MarginNoteUi, AppRoute) -> Unit, onShare: (MarginNoteUi) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val paired = notes.size == 2 && maxWidth >= 640.dp && LocalDensity.current.fontScale <= 1.5f
        if (paired) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.forEach { note ->
                    androidx.compose.runtime.key(note.id) {
                        MarginNoteRow(note, strings, { onOpen(note, it) },
                            modifier = Modifier.weight(1f).fillMaxHeight(), alignActions = true) { onShare(note) }
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.forEach { note ->
                    androidx.compose.runtime.key(note.id) {
                        MarginNoteRow(note, strings, { onOpen(note, it) }) { onShare(note) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarginNoteRow(
    note: MarginNoteUi, strings: UiStrings, onOpen: (AppRoute) -> Unit,
    modifier: Modifier = Modifier, alignActions: Boolean = false, onShare: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth().testTag("marginalia-note-${note.id}"),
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
            if (alignActions) Spacer(Modifier.weight(1f))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = if (note.evidence == null) Arrangement.End else Arrangement.SpaceBetween) {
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
    val note = state.sharing?.takeIf(state::canShare) ?: return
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
        if (!state.canShare(note) || shareBlock(note.fact, hideDates, numbersOnly) != null) return
        val name = "tripventory-marginalia-${format.widthPx}x${format.heightPx}.png"
        val bytes = encodePng(renderWrappedBitmap(model, format, measurer, fonts))
        val ok = bytes != null && state.canShare(note) &&
            shareBlock(note.fact, hideDates, numbersOnly) == null && saveFile(name, "image/png", bytes, share)
        message = if (ok) strings.text(UiTextWrapped.SAVED, name) else strings.text(UiTextWrapped.SAVE_FAILED)
    }
    Dialog(onDismissRequest = { state.sharing = null }) {
        Surface(
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().testTag("marginalia-share-dialog"),
        ) {
            BoxWithConstraints {
                val largePreview = maxWidth >= 440.dp && maxHeight >= 760.dp && LocalDensity.current.fontScale <= 1.5f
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
                        val previewWidth = when (format) {
                            WrappedFormat.STORY_9_16 -> if (largePreview) 256.dp else 232.dp
                            WrappedFormat.PORTRAIT_4_5 -> if (largePreview) 332.dp else 300.dp
                        }
                        WrappedPreview(model, format, fonts, Modifier.widthIn(max = previewWidth).fillMaxWidth().testTag("marginalia-preview"))
                    } else {
                        Text(
                            strings.text(if (block == ShareBlock.DATES) UiTextMarginalia.BLOCKED_DATES else UiTextMarginalia.BLOCKED_NAMES),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("marginalia-blocked").semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    MarginaliaExportControls(strings, block == null, { save(true) }, { save(false) }) { state.sharing = null }
                    message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("marginalia-export-message").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        }
    }
}

/** Both destinations perform the same local export; neither is visually subordinate. */
@Composable
internal fun MarginaliaExportControls(strings: UiStrings, enabled: Boolean, share: () -> Unit, save: () -> Unit, close: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 240.dp || LocalDensity.current.fontScale > 1.5f
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (stack) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MarginaliaExportButton(strings.text(UiTextWrapped.SHARE), "marginalia-export-share", enabled, Modifier.fillMaxWidth(), share)
                    MarginaliaExportButton(strings.text(UiTextWrapped.SAVE), "marginalia-export-save", enabled, Modifier.fillMaxWidth(), save)
                }
            } else {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MarginaliaExportButton(strings.text(UiTextWrapped.SHARE), "marginalia-export-share", enabled, Modifier.weight(1f).fillMaxHeight(), share)
                    MarginaliaExportButton(strings.text(UiTextWrapped.SAVE), "marginalia-export-save", enabled, Modifier.weight(1f).fillMaxHeight(), save)
                }
            }
            TextButton(onClick = close, modifier = Modifier.heightIn(min = 48.dp).testTag("marginalia-close")) {
                Text(strings.text(UiTextMarginalia.CLOSE))
            }
        }
    }
}

@Composable
private fun MarginaliaExportButton(label: String, tag: String, enabled: Boolean, modifier: Modifier, action: () -> Unit) {
    FilledTonalButton(onClick = action, enabled = enabled, modifier = modifier.heightIn(min = 48.dp).testTag(tag)) { Text(label) }
}
