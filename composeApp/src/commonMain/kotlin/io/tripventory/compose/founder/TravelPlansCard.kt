package io.tripventory.compose.founder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.explore.EntitySection
import io.tripventory.shared.api.TravelPlanDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.launch

/** Plans copied from published journeys. Takes no room until the traveller has one. */
@Composable
internal fun TravelPlansCard() {
    val founder = LocalFounder.current ?: return
    val strings = LocalUiStrings.current
    var plans by remember(founder) { mutableStateOf(emptyList<TravelPlanDto>()) }
    LaunchedEffect(founder) { plans = cancellableRunCatching { founder.api.plans() }.getOrDefault(emptyList()) }
    if (plans.isEmpty()) return
    EntitySection(strings.text(UiTextFounder.PLANS_TITLE), Modifier.testTag("travel-plans")) {
        plans.forEach { plan -> TravelPlan(founder, plan) { plans = plans - plan } }
    }
}

@Composable
private fun TravelPlan(founder: FounderScope, plan: TravelPlanDto, onDeleted: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var confirming by remember(plan.id) { mutableStateOf(false) }
    var busy by remember(plan.id) { mutableStateOf(false) }
    var error by remember(plan.id) { mutableStateOf<UserFacingError?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(plan.title, style = MaterialTheme.typography.titleMedium)
        FounderNote(strings.text(UiTextFounder.PLANS_STARTS, strings.date(plan.startsOn)))
        plan.stops.forEach { stop ->
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { founder.navigate(AppRoute.EntityCard(stop.geoEntityId)) }
                    .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) { Text(stop.name, style = MaterialTheme.typography.titleSmall); FounderNote(strings.date(stop.plannedOn)) }
                FounderChevron()
            }
        }
        if (confirming) {
            Text(strings.text(UiTextFounder.PLANS_DELETE_CONFIRM), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("travel-plan-delete-confirm"), onClick = {
                    focus.clearFocus(force = true); busy = true; error = null
                    scope.launch {
                        cancellableRunCatching { founder.api.deletePlan(plan.id) }.onSuccess { onDeleted() }
                            .onFailure { error = userFacingError(it, strings.text(UiTextFounder.ACTION_FAILED)) }
                        busy = false
                    }
                }) { Text(strings.text(UiTextFounder.PLANS_DELETE), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { focus.clearFocus(force = true); confirming = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text(UiTextFounder.PLANS_KEEP)) }
            }
        } else {
            FounderLink(strings.text(UiTextFounder.PLANS_DELETE), Modifier.testTag("travel-plan-delete")) { confirming = true }
        }
        error?.let { ErrorBanner(it) }
    }
}
