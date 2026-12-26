package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.ExploreSection
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.flow.first

private val widgets = listOf(ExploreSection.COLLECTIONS, ExploreSection.LEDGER)

private fun AppRoute.overviewWidget(): ExploreSection? =
    (this as? AppRoute.Explore)?.let { ExploreSection.fromSegment(it.section) }?.takeIf { it in widgets }

/** Legacy links address the final Overview items, after the optional dashboard and rarity cards. */
@Composable
internal fun OverviewAnchor(route: AppRoute, list: LazyListState) {
    val target = route.overviewWidget() ?: return
    LaunchedEffect(route, list) {
        val count = snapshotFlow { list.layoutInfo.totalItemsCount }.first { it >= widgets.size }
        list.scrollToItem(count - widgets.size + widgets.indexOf(target))
    }
}

internal fun LazyListScope.overviewPlaceWidgets(
    route: AppRoute,
    viewportHeight: Dp,
    content: @Composable (ExploreSection) -> Unit,
) {
    val target = route.overviewWidget()
    widgets.forEach { widget ->
        item(key = "overview-${widget.name}") {
            // Reserve enough height to keep the target mounted as earlier cards finish loading.
            Box(Modifier.heightIn(min = if (widget == target) viewportHeight else 0.dp)) {
                content(widget)
            }
        }
    }
}
