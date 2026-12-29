package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.explore.ExploreSection
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.flow.first

private val widgets = listOf(ExploreSection.COLLECTIONS, ExploreSection.LEDGER)

internal fun AppRoute.overviewWidget(): ExploreSection? =
    (this as? AppRoute.Explore)?.let { ExploreSection.fromSegment(it.section) }?.takeIf { it in widgets }

/** Legacy links address the Overview widget items using the exact preceding item count, immune to trailing footers and async insertions. */
@Composable
internal fun OverviewAnchor(route: AppRoute, list: LazyListState, itemsBeforeWidgets: Int) {
    val target = route.overviewWidget() ?: return
    val targetKey = "overview-${target.name}"
    var anchored by remember(route) { mutableStateOf(false) }
    var lastBefore by remember(route) { mutableStateOf(itemsBeforeWidgets) }
    LaunchedEffect(route, list, itemsBeforeWidgets) {
        if (anchored && itemsBeforeWidgets == lastBefore) return@LaunchedEffect
        if (anchored && (list.isScrollInProgress || list.layoutInfo.visibleItemsInfo.any { it.key == targetKey })) {
            lastBefore = itemsBeforeWidgets
            return@LaunchedEffect
        }
        val targetIndex = itemsBeforeWidgets + widgets.indexOf(target)
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > targetIndex }
        if (!list.isScrollInProgress) {
            list.scrollToItem(targetIndex)
            anchored = true
            lastBefore = itemsBeforeWidgets
        }
    }
}

/**
 * Lazy layout can precompose a widget outside the viewport. Only real exposure or an
 * explicit legacy progress link should start the catalogue-backed ledger.
 */
@Composable
internal fun rememberOverviewLedgerDemand(
    route: AppRoute,
    list: LazyListState,
    accountNamespace: String,
): Boolean {
    val explicit = route.overviewWidget() == ExploreSection.LEDGER
    var demanded by remember(accountNamespace, list) { mutableStateOf(false) }
    LaunchedEffect(accountNamespace, list, explicit) {
        if (demanded) return@LaunchedEffect
        if (!explicit) snapshotFlow {
            val layout = list.layoutInfo
            layout.visibleItemsInfo.any { item ->
                item.key == "overview-LEDGER" &&
                    item.offset < layout.viewportEndOffset &&
                    item.offset + item.size > layout.viewportStartOffset
            }
        }.first { it }
        demanded = true
    }
    return explicit || demanded
}

internal fun LazyListScope.overviewPlaceWidgets(
    route: AppRoute,
    viewportHeight: Dp,
    ledgerDemanded: Boolean,
    content: @Composable (ExploreSection) -> Unit,
) {
    val target = route.overviewWidget()
    widgets.forEach { widget ->
        item(key = "overview-${widget.name}") {
            // Reserve enough height to keep the target mounted as earlier cards finish loading.
            Box(Modifier.heightIn(min = if (widget == target) viewportHeight else 0.dp)) {
                if (widget == ExploreSection.LEDGER && !ledgerDemanded) {
                    LoadingState(tag = "explore-ledger-loading")
                } else {
                    content(widget)
                }
            }
        }
    }
}
