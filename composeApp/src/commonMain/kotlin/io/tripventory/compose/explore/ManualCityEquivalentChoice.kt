package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.story.CityEquivalentBanner
import io.tripventory.compose.story.UiTextStory
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.CheckInDates

internal data class ManualCityEquivalentChoice(
    val resolution: ManualCityEquivalent,
    val justTheTown: Boolean,
    val attraction: EntityDetailDto?,
    val ready: Boolean,
    val historicalOnlyTown: Boolean,
    val toggleTown: () -> Unit,
    val retry: () -> Unit,
    val retryAvailable: Boolean = true,
)

@Composable
internal fun rememberManualCityEquivalentChoice(
    api: TravelDataApi,
    accountNamespace: String,
    entityId: String?,
    entityType: String?,
    dates: CheckInDates?,
    justTownOverride: Boolean? = null,
    onTownChanged: ((Boolean) -> Unit)? = null,
    allowOfflineCity: Boolean = true,
): ManualCityEquivalentChoice {
    val language = LocalUiStrings.current.language.code
    val disconnected by OfflineMode.disconnected.collectAsState()
    val isCity = entityId != null && entityType == "CITY"
    // A changed identity, language or account must not briefly reuse the previous lookup.
    var resolution by remember(api, accountNamespace, entityId, entityType, language, disconnected, allowOfflineCity) {
        mutableStateOf<ManualCityEquivalent>(
            when {
                !isCity -> ManualCityEquivalent.None
                disconnected -> offlineCityResolution(allowOfflineCity)
                else -> ManualCityEquivalent.Loading
            },
        )
    }
    var localJustTown by remember(api, accountNamespace, entityId, entityType) { mutableStateOf(false) }
    val justTown = justTownOverride ?: localJustTown
    var attempt by remember(api, accountNamespace, entityId, entityType, language) { mutableIntStateOf(0) }
    LaunchedEffect(api, accountNamespace, entityId, entityType, language, attempt, disconnected, allowOfflineCity) {
        if (entityId != null && entityType == "CITY") {
            resolution = resolveManualCityEquivalent(api, entityId, entityType, allowOfflineCity = allowOfflineCity)
        }
    }
    val historicalOnlyTown = resolution is ManualCityEquivalent.Mapped && dates != null &&
        resolution.selectedAttraction(false, dates) == null
    return ManualCityEquivalentChoice(
        resolution = resolution,
        justTheTown = justTown,
        attraction = resolution.selectedAttraction(justTown, dates),
        ready = resolution.canConfirm(justTown),
        historicalOnlyTown = historicalOnlyTown,
        toggleTown = { if (onTownChanged != null) onTownChanged(!justTown) else localJustTown = !justTown },
        retry = {
            if (!OfflineMode.disconnected.value) {
                resolution = ManualCityEquivalent.Loading
                attempt++
            }
        },
        retryAvailable = !disconnected,
    )
}

@Composable
internal fun ManualCityEquivalentControl(cityName: String, choice: ManualCityEquivalentChoice, enabled: Boolean, occurrenceSuffix: String = "") {
    val strings = LocalUiStrings.current
    when (val resolution = choice.resolution) {
        ManualCityEquivalent.None -> Unit
        is ManualCityEquivalent.Mapped -> {
            if (choice.historicalOnlyTown) {
                Text(
                    strings.text(UiTextStory.MANUAL_EQUIVALENT_HISTORICAL, cityName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("manual-equivalent-historical"),
                )
            } else {
                CityEquivalentBanner(cityName, resolution.equivalent, choice.justTheTown, choice.toggleTown, enabled = enabled, occurrenceSuffix = occurrenceSuffix)
            }
        }
        ManualCityEquivalent.Loading, ManualCityEquivalent.Unavailable -> Column(
            Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val loading = resolution == ManualCityEquivalent.Loading
            Text(
                if (choice.justTheTown) cityName else strings.text(
                    if (loading) UiTextStory.MANUAL_EQUIVALENT_LOADING else UiTextStory.MANUAL_EQUIVALENT_UNAVAILABLE,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = enabled, onClick = choice.toggleTown, modifier = Modifier.testTag("manual-equivalent-town$occurrenceSuffix")) {
                    Text(strings.text(if (choice.justTheTown) UiTextStory.REVIEW_SHOW_ATTRACTION else UiTextStory.REVIEW_JUST_THE_TOWN))
                }
                if (!loading) TextButton(enabled = enabled && choice.retryAvailable, onClick = choice.retry, modifier = Modifier.testTag("manual-equivalent-retry$occurrenceSuffix")) {
                    Text(strings.text(UiText.STATE_RETRY))
                }
            }
        }
    }
}
