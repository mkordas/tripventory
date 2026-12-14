package io.tripventory.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.russhwolf.settings.Settings
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.SettingsCacheStorage
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.json.Json

internal object UiTextMarginNote {
    const val TITLE = "marginnote.title"
    const val NOT_TODAY = "marginnote.not_today"
}

/** Account-partitioned store for [MarginNoteDayState]; unreadable storage falls back to an empty day. */
internal class MarginNoteDayStore(private val storage: OfflineCacheStorage = SettingsCacheStorage()) {
    constructor(settings: Settings) : this(SettingsCacheStorage(settings))

    private val json = Json { ignoreUnknownKeys = true }

    internal fun storageKey(accountNamespace: String): String =
        "tripventory.prefs.${accountNamespace.trim().ifEmpty { "local" }}.overview.margin_note"

    fun load(accountNamespace: String): MarginNoteDayState {
        val raw = runCatching { storage.getStringOrNull(storageKey(accountNamespace)) }.getOrNull()
            ?: return MarginNoteDayState()
        return runCatching { json.decodeFromString(MarginNoteDayState.serializer(), raw) }
            .getOrDefault(MarginNoteDayState())
    }

    fun save(accountNamespace: String, state: MarginNoteDayState) {
        bestEffort {
            storage.putString(storageKey(accountNamespace), json.encodeToString(MarginNoteDayState.serializer(), state))
        }
    }
}

/**
 * The daily Margin Note (TV-396): one sentence, its evidence and one action. Renders nothing while loading, when no
 * provider has a note, offline, disabled or after "Not today". Zero reads happen while [enabled] is false.
 */
@Composable
internal fun MarginNoteCard(
    accountNamespace: String,
    enabled: Boolean,
    onOpenRoute: (AppRoute) -> Unit,
    providers: List<MarginNoteProvider> = MarginNoteProviders.production,
    store: MarginNoteDayStore = remember { MarginNoteDayStore() },
    today: () -> LocalDate = { Clock.System.todayIn(TimeZone.currentSystemDefault()) },
    modifier: Modifier = Modifier
) {
    var note by remember(accountNamespace) { mutableStateOf<MarginNote?>(null) }
    var shownOn by remember(accountNamespace) { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(accountNamespace, enabled, providers) {
        note = null
        val date = today()
        shownOn = date
        val resolution = MarginNoteSelector.resolve(enabled, providers, date, store.load(accountNamespace))
        if (resolution.note != null || resolution.state.dismissed) store.save(accountNamespace, resolution.state)
        note = resolution.note
    }
    val shown = note ?: return
    val strings = LocalUiStrings.current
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
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.action?.let { action ->
                    TextButton(onClick = { onOpenRoute(action.route) }, modifier = Modifier.testTag("margin-note-action")) {
                        Text(action.label)
                    }
                }
                TextButton(
                    onClick = {
                        val day = (shownOn ?: today()).toString()
                        val state = store.load(accountNamespace).let { if (it.date == day) it else MarginNoteDayState(date = day) }
                        store.save(accountNamespace, state.copy(dismissed = true))
                        note = null
                    },
                    modifier = Modifier.testTag("margin-note-dismiss")
                ) { Text(strings.text(UiTextMarginNote.NOT_TODAY)) }
            }
        }
    }
}
