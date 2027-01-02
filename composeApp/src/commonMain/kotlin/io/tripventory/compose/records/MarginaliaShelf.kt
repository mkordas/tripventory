package io.tripventory.compose.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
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

internal sealed interface MarginaliaLoad {
    data object Loading : MarginaliaLoad
    data object Failed : MarginaliaLoad
    /** This client has no private projection reader. */
    data object Unsupported : MarginaliaLoad
    data class Ready(val summary: MarginaliaSummaryDto, val stamp: PrivateReadRevocations) : MarginaliaLoad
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
    internal val shelfItemCount: Int get() {
        if (!visible) return 0
        val visibleCount = if (expanded) notes.size else minOf(notes.size, COLLAPSED_NOTES)
        return 1 + (visibleCount + 1) / 2 + (if (notes.size > COLLAPSED_NOTES) 1 else 0)
    }

    internal fun sourceCurrent(): Boolean =
        !retired && enabled && liveSource() && !OfflineMode.disconnected.value &&
            cache.privateFlightHistoryStorageAvailable && !briefingHistoryWasDenied(cache) &&
            marginaliaSourceScopes.all { key ->
                !cache.privateReadDenied(key) && sourceStamp.currentFor(cache.privateReadRevocations.value, key)
            }

    internal fun authorized(): Boolean = sourceCurrent() && !cache.privateReadDenied(MARGINALIA_SCOPE) &&
        ownStamp?.currentFor(cache.privateReadRevocations.value, MARGINALIA_SCOPE) == true

    // A terminal resource failure is not an everlasting predecessor-loading state.
    internal fun updateLoadPresentation(load: MarginaliaLoad?, authorized: Boolean, apiAvailable: Boolean,
        packAvailable: Boolean, templateFailed: Boolean) {
        val current = sourceCurrent()
        val ready = load is MarginaliaLoad.Ready
        failed = current && (load == MarginaliaLoad.Failed || (ready && (!authorized || templateFailed)))
        loading = current && (load == null && apiAvailable || load == MarginaliaLoad.Loading ||
            (ready && authorized && !packAvailable && !templateFailed))
    }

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

/**
 * One route/account-owned request, independent of the presentation's changing history key.
 * A received refusal belongs to the owner, not to the lazy effect that happened to await it.
 */
internal class MarginaliaReader(private val cache: OfflineReadCache, private val scope: CoroutineScope) {
    private var request: Deferred<MarginaliaLoad>? = null
    private var requestKey: Any? = null
    private var consumedRetry: Any? = null

    suspend fun read(
        presentationKey: Any, retry: Any?, stamp: PrivateReadRevocations,
        ownerCurrent: () -> Boolean, sourceCurrent: () -> Boolean,
        fetch: suspend () -> MarginaliaSummaryDto?,
    ): MarginaliaLoad {
        val key = MARGINALIA_SCOPE
        fun current() = ownerCurrent() && sourceCurrent() && !OfflineMode.disconnected.value &&
            stamp.accountEpoch == cache.privateReadRevocations.value.accountEpoch
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!current()) return MarginaliaLoad.Failed
            val previous = request
            if (previous != null) {
                if (requestKey === presentationKey) return previous.await().takeIf { current() } ?: MarginaliaLoad.Failed
                if (!previous.isCompleted) {
                    // New history/refresh keys must await the earlier refusal, not supersede it.
                    previous.await()
                    continue
                }
            }
            if (cache.privateReadDenied(key) && (retry == null || consumedRetry === retry))
                return MarginaliaLoad.Failed
            val next = scope.async(start = CoroutineStart.LAZY) {
                if (!current()) return@async MarginaliaLoad.Failed
                consumedRetry = retry
                val attempt = cache.beginPrivateRead(key)
                val result = cancellableRunCatching { fetch() }
                if (isAuthoritativeDenial(result.exceptionOrNull())) {
                    withContext(NonCancellable) {
                        if (ownerCurrent() && stamp.accountEpoch == cache.privateReadRevocations.value.accountEpoch &&
                            cache.currentPrivateRead(key, attempt)) cache.resolvePrivateRead(key, attempt, false)
                    }
                    return@async MarginaliaLoad.Failed
                }
                currentCoroutineContext().ensureActive()
                if (!current() || !cache.currentPrivateRead(key, attempt)) return@async MarginaliaLoad.Failed
                val summary = result.getOrNull()
                    ?: return@async if (result.isSuccess) MarginaliaLoad.Unsupported else MarginaliaLoad.Failed
                if (!cache.resolvePrivateRead(key, attempt, true, grantCurrent = ::current)) return@async MarginaliaLoad.Failed
                currentCoroutineContext().ensureActive()
                if (!current() || !cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key))
                    return@async MarginaliaLoad.Failed
                MarginaliaLoad.Ready(summary, cache.privateReadRevocations.value)
            }
            requestKey = presentationKey
            request = next
            next.start()
            return next.await().takeIf { current() } ?: MarginaliaLoad.Failed
        }
    }
}

@Composable
private fun rememberMarginaliaReader(cache: OfflineReadCache, api: TravelDataApi?, account: String, enabled: Boolean, ownerKey: Any?): MarginaliaReader =
    key(cache, api, account, enabled, ownerKey) {
        val scope = rememberCoroutineScope()
        remember { MarginaliaReader(cache, scope) }
    }

/** Only an authorized, current read may publish a note. No private projection is persisted. */
@Composable
internal fun rememberMarginaliaShelf(
    api: TravelDataApi?,
    accountKey: String,
    cache: OfflineReadCache,
    refreshKey: Any?,
    liveSource: () -> Boolean,
    ownerCurrent: () -> Boolean,
    enabled: Boolean,
    strings: UiStrings,
    ownerKey: Any?,
): MarginaliaShelfState {
    val frame = privateHistoryFrame(cache, marginaliaSourceScopes)
    val observedOwnDenials by cache.privateReadDenials.collectAsState()
    val observedOwnRevocations by cache.privateReadRevocations.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    val reader = rememberMarginaliaReader(cache, api, accountKey, enabled, ownerKey)
    var retry by remember(reader) { mutableStateOf<Any?>(null) }
    val language = strings.language.code
    val state = remember(api, accountKey, cache, refreshKey, enabled, frame.key, frame.denied, disconnected, retry, language, ownerKey) {
        MarginaliaShelfState(cache, cache.privateReadRevocations.value, { ownerCurrent() && liveSource() }, enabled) { retry = Any() }
    }
    DisposableEffect(state) { onDispose { state.retire() } }
    var load by remember(state) { mutableStateOf<MarginaliaLoad?>(null) }
    var templates by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }
    var templateFailed by remember(language, enabled, disconnected, retry) { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (!state.enabled || api == null || !state.sourceCurrent()) return@LaunchedEffect
        load = MarginaliaLoad.Loading
        val result = reader.read(state, retry, cache.privateReadRevocations.value, ownerCurrent, state::sourceCurrent) {
            api.marginalia()
        }
        currentCoroutineContext().ensureActive()
        if (!state.sourceCurrent()) return@LaunchedEffect
        if (result is MarginaliaLoad.Ready) {
            if (!result.stamp.currentFor(cache.privateReadRevocations.value, MARGINALIA_SCOPE) ||
                cache.privateReadDenied(MARGINALIA_SCOPE)) {
                load = MarginaliaLoad.Failed
                return@LaunchedEffect
            }
            state.ownStamp = result.stamp
        }
        load = result
    }
    LaunchedEffect(language, enabled, disconnected, retry) {
        if (!enabled || disconnected || templates?.first == language) return@LaunchedEffect
        cancellableRunCatching {
            language to Utf8Properties.parseStrict(
                readBundledResourceBytes("files/catalogue/marginalia-i18n/$language.properties").decodeToString(),
            )
        }.onSuccess { templates = it }.onFailure { templateFailed = true }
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
    state.updateLoadPresentation(load, authorized, api != null, pack != null, templateFailed)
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
            EqualHeightMarginaliaPair { index, measureOnly ->
                val note = notes[index]
                androidx.compose.runtime.key(note.id) {
                    MarginNoteRow(note, strings, { if (!measureOnly) onOpen(note, it) },
                        alignActions = !measureOnly, exposeTags = !measureOnly) { if (!measureOnly) onShare(note) }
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
    modifier: Modifier = Modifier, alignActions: Boolean = false, exposeTags: Boolean = true, onShare: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth().then(if (exposeTags) Modifier.testTag("marginalia-note-${note.id}") else Modifier),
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
            // Measure the same inter-child gap before assigning the display spacer its weight.
            else if (!exposeTags) Spacer(Modifier.height(0.dp))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = if (note.evidence == null) Arrangement.End else Arrangement.SpaceBetween) {
                note.evidence?.let { evidence ->
                    TextButton(
                        onClick = { onOpen(marginRoute(evidence)) },
                        // The link lines up with the sentence above it.
                        contentPadding = PaddingValues(end = 12.dp),
                        modifier = Modifier.heightIn(min = 48.dp).then(if (exposeTags) Modifier.testTag("marginalia-evidence-${note.id}") else Modifier),
                    ) { Text(strings.text(evidenceLabel(evidence.kind)), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                TextButton(
                    onClick = onShare,
                    // No inner padding, so it stays on the card's edge when it wraps under the link.
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.heightIn(min = 48.dp).then(if (exposeTags) Modifier.testTag("marginalia-share-${note.id}") else Modifier),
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
                EqualHeightMarginaliaPair { index, measureOnly ->
                    val tag = if (index == 0) "marginalia-export-share" else "marginalia-export-save"
                    val label = strings.text(if (index == 0) UiTextWrapped.SHARE else UiTextWrapped.SAVE)
                    MarginaliaExportButton(label, if (measureOnly) null else tag, enabled, Modifier.fillMaxWidth(),
                        if (measureOnly) ({}) else if (index == 0) share else save)
                }
            }
            TextButton(onClick = close, modifier = Modifier.heightIn(min = 48.dp).testTag("marginalia-close")) {
                Text(strings.text(UiTextMarginalia.CLOSE))
            }
        }
    }
}

@Composable
private fun MarginaliaExportButton(label: String, tag: String?, enabled: Boolean, modifier: Modifier, action: () -> Unit) {
    FilledTonalButton(onClick = action, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)) { Text(label) }
}

/**
 * IntrinsicSize.Min can understate the actual text height (e.g. German hero and share label).
 * First measure each natural child at its final column width, without vertical constraint or
 * action-alignment weight. Then measure the two displayed children at the larger actual height.
 * The probes are never placed and carry no action tags. No font-size or overflow reduction.
 */
@Composable
private fun EqualHeightMarginaliaPair(content: @Composable (index: Int, measureOnly: Boolean) -> Unit) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        check(constraints.hasBoundedWidth)
        val gap = 8.dp.roundToPx()
        val firstWidth = (constraints.maxWidth - gap) / 2
        val widths = intArrayOf(firstWidth, constraints.maxWidth - gap - firstWidth)
        val naturalHeight = widths.indices.maxOf { index ->
            subcompose("measure-$index") { content(index, true) }.single()
                .measure(Constraints.fixedWidth(widths[index])).height
        }
        val height = naturalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        val children = widths.indices.map { index ->
            subcompose("display-$index") { content(index, false) }.single()
                .measure(Constraints.fixed(widths[index], height))
        }
        layout(constraints.maxWidth, height) {
            children[0].placeRelative(0, 0)
            children[1].placeRelative(firstWidth + gap, 0)
        }
    }
}
