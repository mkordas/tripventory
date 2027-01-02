package io.tripventory.compose.aviation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import io.tripventory.shared.flight.AviationAlbumId

/** Only UI choices, scoped to this account and private history generation. */
internal class CollectionJournal(
    private val cache: OfflineReadCache? = null,
    val navigate: (AppRoute) -> Unit,
) {
    val ownershipState = mutableStateOf(AircraftOwnershipFilter.COLLECTED)
    var ownership by ownershipState
    val scopeState = mutableStateOf<io.tripventory.shared.flight.AircraftCollectionScope?>(null)
    var scope by scopeState
    val sortState = mutableStateOf(AircraftSortOrder.RAREST)
    var sort by sortState
    val makerState = mutableStateOf<String?>(null)
    var maker by makerState
    val filtersState = mutableStateOf(false)
    var filters by filtersState
    val queryState = mutableStateOf("")
    var query by queryState
    var tier by mutableStateOf<String?>(null)
    var goalOnly by mutableStateOf(false)
    private val goalCodec = SetSerializer(String.serializer())
    var goals by mutableStateOf(cache?.load(OfflineReadCache.KEY_AIRCRAFT_GOALS, goalCodec).orEmpty())
        private set

    fun toggleGoal(code: String) {
        goals = if (code in goals) goals - code else goals + code
        if (goals.isEmpty()) goalOnly = false
        cache?.save(OfflineReadCache.KEY_AIRCRAFT_GOALS, goalCodec, goals)
    }
    var album by mutableStateOf<AviationAlbumId?>(null)
    var airline by mutableStateOf<String?>(null)
    var category by mutableStateOf("aircraft")
    val limitState = mutableStateOf(12)
    var limit by limitState

    /** A trophy tier measures achievement progress, not the rarity of individual collected items. */
    fun openCollected(section: String) {
        ownership = AircraftOwnershipFilter.COLLECTED
        query = ""
        maker = null
        scope = null
        goalOnly = false
        limit = 12
        open(section)
    }

    fun open(section: String, rarity: String? = null) {
        category = section
        album = null
        airline = null
        tier = rarity
        if (rarity != null) {
            ownership = AircraftOwnershipFilter.COLLECTED
            query = ""
            maker = null
            scope = null
            goalOnly = false
        }
        navigate(AppRoute.FlightsCollection(section))
    }
}

internal val LocalJournal = staticCompositionLocalOf<CollectionJournal?> { null }

@Composable
internal fun journalText(key: String) = LocalUiStrings.current.text("aviation.journal.$key")

@Composable
internal fun CollectionSearch(query: String, update: (String) -> Unit) {
    OutlinedTextField(
        value = query, onValueChange = update,
        singleLine = true, label = { Text(journalText("search")) },
        modifier = Modifier.fillMaxWidth().testTag("collection-search"),
        trailingIcon = if (query.isBlank()) null else {
            { TextButton(onClick = { update("") }) { Text("×") } }
        },
    )
}

@Composable
internal fun GoalButton(code: String) {
    val journal = LocalJournal.current ?: return
    val selected = code in journal.goals
    FilterChip(
        selected = selected,
        onClick = {
            journal.toggleGoal(code)
        },
        label = { Text((if (selected) "★ " else "☆ ") + journalText("goal")) },
        modifier = Modifier.testTag("goal-$code"),
    )
}

@Composable
internal fun RaritySelection() {
    val journal = LocalJournal.current ?: return
    val tier = journal.tier ?: return
    TextButton(onClick = { journal.tier = null }) { Text("$tier  ×") }
}
