package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.explore.ExploreSection
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.flow.first

private val widgets = listOf(ExploreSection.COLLECTIONS, ExploreSection.LEDGER)

internal fun AppRoute.overviewWidget(): ExploreSection? =
    (this as? AppRoute.Explore)?.let { ExploreSection.fromSegment(it.section) }?.takeIf { it in widgets }

/** Once the traveller scrolls, a delayed insert must not reassert the link. */
internal fun mayReanchorOverviewWidget(retired: Boolean, anchored: Boolean, previousCount: Int, count: Int,
    scrolling: Boolean, targetVisible: Boolean): Boolean = !retired && !scrolling &&
    (!anchored || (count != previousCount && !targetVisible))

/** Root scroll retirement outlives lazy disposal/recreation of the nested discovery hub. */
internal val LocalOverviewAnchorRetired = compositionLocalOf<State<Boolean>?> { null }

internal data class OverviewAnchorBinding(val modifier: Modifier, val retired: State<Boolean>)

/** Legacy links address the Overview widget items using the exact preceding item count. */
@Composable
internal fun OverviewAnchor(route: AppRoute, list: LazyListState, itemsBeforeWidgets: Int): OverviewAnchorBinding? {
    val target = route.overviewWidget() ?: return null
    val targetKey = "overview-${target.name}"
    var anchored by remember(route, list) { mutableStateOf(false) }
    var lastBefore by remember(route, list) { mutableStateOf(itemsBeforeWidgets) }
    val retired = remember(route, list) { mutableStateOf(false) }
    fun canMove() = mayReanchorOverviewWidget(retired.value, anchored, lastBefore, itemsBeforeWidgets,
        list.isScrollInProgress, list.layoutInfo.visibleItemsInfo.any { it.key == targetKey })
    LaunchedEffect(route, list, itemsBeforeWidgets, retired.value) {
        if (retired.value) return@LaunchedEffect
        if (anchored && !canMove()) {
            lastBefore = itemsBeforeWidgets
            return@LaunchedEffect
        }
        val targetIndex = itemsBeforeWidgets + widgets.indexOf(target)
        snapshotFlow { retired.value || (list.layoutInfo.totalItemsCount > targetIndex && !list.isScrollInProgress) }.first { it }
        if (canMove()) {
            list.scrollToItem(targetIndex)
            anchored = true
            lastBefore = itemsBeforeWidgets
        }
    }
    // Observe real manual intent even when a short gesture has already settled by
    // the time a delayed response changes the preceding item count. Programmatic
    // anchoring and ordinary layout changes do not emit these input events.
    val modifier = Modifier.pointerInput(route, list) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Scroll || event.changes.any { it.pressed && it.positionChanged() }) {
                    retired.value = true
                }
            }
        }
    }.onPreviewKeyEvent { event ->
        if (overviewRarityScrollKey(event.key, event.type)) retired.value = true
        false
    }
    return OverviewAnchorBinding(modifier, retired)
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
    anchorRetired: State<Boolean>?,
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
                    CompositionLocalProvider(LocalOverviewAnchorRetired provides anchorRetired) {
                        content(widget)
                    }
                }
            }
        }
    }
}
