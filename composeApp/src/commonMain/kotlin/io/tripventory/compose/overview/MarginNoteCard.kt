package io.tripventory.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.LocalOffline
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

internal object UiTextMarginNote {
    const val TITLE = "marginnote.title"
    const val NOT_TODAY = "marginnote.not_today"
    const val OPEN_LOGBOOK = "marginnote.open_logbook"
    const val OPEN_FLIGHT = "marginnote.open_flight"
    const val OPEN_PLACE = "marginnote.open_place"
    const val OPEN_COUNTRIES = "marginnote.open_countries"
    const val SCENARIO_SETS = "marginnote.scenario_sets"
    const val SCENARIO_AIRPORTS = "marginnote.scenario_airports"
}

/** Managed account cache; retirement/erasure invalidates the in-process fallback before any stale write. */
internal class MarginNoteDayStore(private val cache: OfflineReadCache) {
    private val accountEpoch = cache.privateReadRevocations.value.accountEpoch
    private var memory: MarginNoteDayState? = null
    private fun current() = cache.privateReadRevocations.value.accountEpoch == accountEpoch

    fun load(): MarginNoteDayState {
        if (!current()) { memory = null; return MarginNoteDayState() }
        return memory ?: runCatching { cache.load(OfflineReadCache.KEY_MARGIN_NOTE_DAY, MarginNoteDayState.serializer()) }.getOrNull()
            ?: MarginNoteDayState()
    }

    fun save(state: MarginNoteDayState) {
        if (!current()) { memory = null; return }
        memory = state
        io.tripventory.shared.common.bestEffort { cache.save(OfflineReadCache.KEY_MARGIN_NOTE_DAY, MarginNoteDayState.serializer(), state) }
    }
}

internal val LocalMarginNoteDayStore = staticCompositionLocalOf<MarginNoteDayStore?> { null }

private class MarginNoteLoad { var active = true }

internal fun marginNoteNetworkCurrent(): Boolean =
    !OfflineMode.disconnected.value && !OfflineMode.unreachable.value

/**
 * The daily Margin Note (TV-396/TV-374): one sentence, its evidence and one action. Renders nothing while loading,
 * when no provider has a note, offline, disabled or after "Not today". Zero reads happen while [enabled] is false
 * or the device is offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarginNoteCard(
    accountNamespace: String,
    enabled: Boolean,
    onOpenRoute: (AppRoute) -> Unit,
    providerFactory: (LocalDate, () -> Boolean) -> List<MarginNoteProvider>,
    loadIdentity: Any?,
    ownerCurrent: () -> Boolean,
    store: MarginNoteDayStore,
    today: () -> LocalDate = { Clock.System.todayIn(TimeZone.currentSystemDefault()) },
    modifier: Modifier = Modifier
) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    var date by remember { mutableStateOf(today()) }
    LaunchedEffect(Unit) {
        while (true) {
            date = today()
            delay(15_000)
        }
    }
    val offline = LocalOffline.current || disconnected
    val load = remember(accountNamespace, loadIdentity, enabled, offline, date) { MarginNoteLoad() }
    DisposableEffect(load) { onDispose { load.active = false } }
    fun current() = load.active && enabled && !offline && marginNoteNetworkCurrent() && today() == date && ownerCurrent()
    var note by remember(load) { mutableStateOf<MarginNote?>(null) }
    LaunchedEffect(load) {
        if (!current()) return@LaunchedEffect
        val state = store.load()
        if (state.date == date.toString() && state.dismissed) return@LaunchedEffect
        val resolution = MarginNoteSelector.resolve(
            enabled = enabled,
            providers = providerFactory(date, ::current),
            date = date,
            state = state,
            online = true,
            current = ::current,
        )
        requireMarginNoteCurrent(::current)
        if (resolution.note != null) store.save(resolution.state)
        note = resolution.note
    }
    if (!current()) return
    val shown = note ?: return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.fillMaxWidth().testTag("margin-note-card")
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.text(UiTextMarginNote.TITLE),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                shown.sentence,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("margin-note-sentence")
            )
            shown.evidence?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("margin-note-evidence"),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                shown.action?.let { action ->
                    TextButton(
                        onClick = {
                            if (current()) {
                                focus.clearFocus(force = true)
                                if (current()) onOpenRoute(action.route)
                            }
                        },
                        modifier = Modifier.testTag("margin-note-action"),
                    ) {
                        Text(action.label)
                    }
                }
                TextButton(
                    onClick = {
                        if (!current()) return@TextButton
                        focus.clearFocus(force = true)
                        if (!current()) return@TextButton
                        val day = date.toString()
                        val state = store.load().let { if (it.date == day) it else MarginNoteDayState(date = day) }
                        store.save(state.copy(dismissed = true))
                        note = null
                    },
                    modifier = Modifier.testTag("margin-note-dismiss")
                ) { Text(strings.text(UiTextMarginNote.NOT_TODAY)) }
            }
        }
    }
}
