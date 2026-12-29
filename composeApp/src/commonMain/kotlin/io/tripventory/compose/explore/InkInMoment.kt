package io.tripventory.compose.explore

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.MotionDurationScale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextVisitEdit
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.explore.InkState as ExploreInkState
import kotlinx.coroutines.launch

internal data class InkInEvent(
    val placeId: String,
    val placeName: String,
    val artKey: String?,
    val categoryCode: String?,
    val visitId: String,
    val activityId: String,
    val postmarkDate: String,
    val afterUndo: (() -> Unit)? = null,
)

internal val LocalInkInMoment = staticCompositionLocalOf<InkInMomentController?> { null }
private val LocalInkInDockHeight = staticCompositionLocalOf<MutableIntState?> { null }

/** Observe the entire compact chrome, including an adaptive multi-row dock. */
@Composable
internal fun InkInNavigationRegion(content: @Composable (Modifier) -> Unit) {
    val height = LocalInkInDockHeight.current
    DisposableEffect(height) {
        onDispose { height?.intValue = 0 }
    }
    content(Modifier.testTag("main-bottom-navigation").onSizeChanged { height?.intValue = it.height })
}

/** Measure the real compact chrome, including navigation insets, beside the nonmodal popup. */
@Composable
internal fun InkInNavigationBar(containerColor: Color, content: @Composable RowScope.() -> Unit) {
    InkInNavigationRegion { measured ->
        NavigationBar(modifier = measured, containerColor = containerColor, content = content)
    }
}

/** Keep the popup within its account and route; navigating never carries old visit actions forward. */
@Composable
internal fun InkInMomentHost(
    accountNamespace: String,
    route: AppRoute,
    api: TravelDataApi,
    exploreStore: ExploreStateStore,
    content: @Composable () -> Unit,
) {
    val controller = remember(accountNamespace, route) { InkInMomentController() }
    val liveSnackbar = remember(accountNamespace) { io.tripventory.compose.live.LiveMomentSnackbarController() }
    val dockHeight = remember { mutableIntStateOf(0) }
    CompositionLocalProvider(
        LocalInkInMoment provides controller,
        LocalInkInDockHeight provides dockHeight,
        io.tripventory.compose.live.LocalLiveMomentSnackbar provides liveSnackbar,
    ) {
        // Keep exactly one selection container for the app. Dialogs and the overlay stay outside it.
        androidx.compose.foundation.text.selection.SelectionContainer(content = content)
        val measuredDock = with(LocalDensity.current) { dockHeight.intValue.toDp() }
        InkInMomentOverlay(
            controller = controller,
            api = api,
            exploreStore = exploreStore,
            dockHeight = measuredDock,
        )
        io.tripventory.compose.live.LiveMomentSnackbarOverlay(
            controller = liveSnackbar,
            api = api,
            dockHeight = measuredDock,
        )
        // One message at a time: a saved visit speaks first.
        io.tripventory.compose.fingerprint.FingerprintNewsBar(route, measuredDock, waiting = controller.visible || liveSnackbar.current != null)
    }
}

/** In-memory queue for ink-in celebration moments; never restored across reloads. */
internal class InkInMomentController {
    private val queue = mutableStateListOf<InkInEvent>()
    var visible by mutableStateOf(false)
        private set
    var summaryMode by mutableStateOf(false)
        private set
    var events by mutableStateOf<List<InkInEvent>>(emptyList())
        private set
    var animationDone by mutableStateOf(false)
        private set
    var undoBusy by mutableStateOf(false)
        private set

    fun enqueue(event: InkInEvent) {
        val known = (queue + events).map { it.placeId }.toSet()
        if (event.placeId in known) return
        if (visible) {
            when {
                summaryMode -> events = events + event
                animationDone && !undoBusy -> {
                    val merged = events + queue + event
                    queue.clear()
                    begin(merged)
                }
                else -> queue += event
            }
            return
        }
        begin(listOf(event))
    }

    private fun begin(batch: List<InkInEvent>) {
        events = batch
        summaryMode = batch.size > 1
        animationDone = summaryMode
        visible = true
    }

    fun onAnimationComplete() {
        if (summaryMode || events.isEmpty()) return
        if (queue.isNotEmpty()) {
            val merged = events + queue
            queue.clear()
            begin(merged)
        } else {
            animationDone = true
        }
    }

    fun dismiss() {
        val pending = queue.toList()
        queue.clear()
        if (pending.isNotEmpty()) {
            begin(pending)
            return
        }
        events = emptyList()
        visible = false
        summaryMode = false
        animationDone = false
    }

    internal fun markUndoBusy(busy: Boolean) {
        undoBusy = busy
    }
}

internal fun qualifiesForInkInMoment(entityType: String, priorInk: ExploreInkState): Boolean =
    entityType == "ATTRACTION" &&
        priorInk != ExploreInkState.INKED &&
        priorInk != ExploreInkState.GO_AGAIN

internal fun qualifiesForInkInMoment(entityType: String, wasVisited: Boolean): Boolean =
    entityType == "ATTRACTION" && !wasVisited

internal fun qualifiesForInkInMoment(
    entityType: String,
    priorInk: ExploreInkState?,
    wasVisited: Boolean?,
): Boolean = when {
    // A loaded detail card can know about earlier visits before the Atlas projection refreshes.
    wasVisited == true -> false
    priorInk != null -> qualifiesForInkInMoment(entityType, priorInk)
    wasVisited == false -> qualifiesForInkInMoment(entityType, wasVisited = false)
    else -> false
}

internal fun inkInPostmarkDate(
    dates: CheckInDates,
    undatedLabel: String,
    todayLabel: String,
    monthName: (Int) -> String,
): String = pickSummary(
    WhenPick.fromVisit(dates.precision, dates.startsOn, dates.endsOn),
    todayLabel,
    undatedLabel,
    monthName,
)

internal fun inkInPostmarkDate(visit: VisitEpisodeDto, undatedLabel: String, todayLabel: String, monthName: (Int) -> String): String =
    inkInPostmarkDate(CheckInDates(visit.precision, visit.startsOn, visit.endsOn), undatedLabel, todayLabel, monthName)

internal fun enqueueInkInMoment(
    controller: InkInMomentController?,
    entityType: String,
    placeId: String,
    placeName: String,
    artKey: String?,
    categoryCode: String?,
    visit: VisitEpisodeDto,
    dates: CheckInDates,
    priorInk: ExploreInkState? = null,
    wasVisited: Boolean? = null,
    undatedLabel: String,
    todayLabel: String,
    monthName: (Int) -> String,
    afterUndo: () -> Unit = {},
) {
    if (controller == null) return
    val qualifies = qualifiesForInkInMoment(entityType, priorInk, wasVisited)
    if (!qualifies) return
    val event = InkInEvent(
        placeId = placeId,
        placeName = placeName,
        artKey = artKey,
        categoryCode = categoryCode,
        visitId = visit.id,
        activityId = visit.activityId,
        postmarkDate = inkInPostmarkDate(dates, undatedLabel, todayLabel, monthName),
        afterUndo = afterUndo,
    )
    controller.enqueue(event)
}

/** Automatic receipts only offer Continue until automatic Undo/suppression is implemented (TV-824). */
internal fun enqueueInkInFromAutomaticReceipt(
    controller: InkInMomentController?,
    entityType: String,
    priorInk: ExploreInkState,
    placeId: String,
    placeName: String,
    artKey: String?,
    categoryCode: String?,
    visit: VisitEpisodeDto,
    undatedLabel: String,
    todayLabel: String,
    monthName: (Int) -> String,
) {
    if (controller == null || !qualifiesForInkInMoment(entityType, priorInk)) return
    controller.enqueue(
        InkInEvent(
            placeId = placeId,
            placeName = placeName,
            artKey = artKey,
            categoryCode = categoryCode,
            visitId = visit.id,
            activityId = visit.activityId,
            postmarkDate = inkInPostmarkDate(visit, undatedLabel, todayLabel, monthName),
        )
    )
}

@Composable
internal fun InkInMomentOverlay(
    controller: InkInMomentController,
    api: TravelDataApi,
    exploreStore: ExploreStateStore?,
    modifier: Modifier = Modifier,
    dockHeight: Dp = 0.dp,
) {
    if (!controller.visible) return
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var systemReduced by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f }
    }
    val primary = controller.events.firstOrNull() ?: return
    var undoFailed by remember(primary.visitId) { mutableStateOf(false) }
    val announcement = when {
        controller.summaryMode -> strings.text(UiTextWorld.EXPLORE_INK_IN_SUMMARY_TITLE, controller.events.size.toLong())
        else -> strings.text(UiTextWorld.EXPLORE_INK_IN_ANNOUNCED, primary.placeName)
    }

    Popup(
        alignment = Alignment.BottomCenter,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        Card(
            modifier = modifier
                .padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 20.dp + dockHeight)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag("ink-in-moment")
                .semantics {
                    contentDescription = announcement
                    liveRegion = LiveRegionMode.Polite
                },
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (controller.summaryMode) {
                    Text(
                        strings.text(UiTextWorld.EXPLORE_INK_IN_SUMMARY_TITLE, controller.events.size.toLong()),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("ink-in-summary-title"),
                    )
                    // Measure the actions outside this scroll area so a tall batch
                    // cannot push Continue below the device viewport.
                    FlowRow(
                        modifier = Modifier.weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .testTag("ink-in-summary-scroll"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        controller.events.forEach { event ->
                            InkInArtTile(event, showPostmark = true, progress = 1f, reducedMotion = true)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            strings.text(UiTextWorld.EXPLORE_INK_IN_TITLE, primary.placeName),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                        )
                        SingleInkInAnimation(
                            event = primary,
                            systemReduced = systemReduced,
                            onComplete = controller::onAnimationComplete,
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val afterUndo = primary.afterUndo
                    if (!controller.summaryMode && afterUndo != null) {
                        TextButton(
                            enabled = !controller.undoBusy && controller.animationDone,
                            onClick = {
                                scope.launch {
                                    controller.markUndoBusy(true)
                                    undoFailed = false
                                    try {
                                        cancellableRunCatching { api.deleteVisit(primary.visitId) }
                                            .onSuccess {
                                                afterUndo()
                                                // Dismiss removes this composition and cancels its scope.
                                                // Refresh the shared Explore state while the scope is still mounted.
                                                cancellableRunCatching { exploreStore?.refresh() }
                                                controller.dismiss()
                                            }
                                            .onFailure { undoFailed = true }
                                    } finally {
                                        controller.markUndoBusy(false)
                                    }
                                }
                            },
                            modifier = Modifier.testTag("ink-in-undo"),
                        ) { Text(strings.text(UiTextWorld.EXPLORE_INK_IN_UNDO)) }
                    }
                    FilledTonalButton(
                        enabled = !controller.undoBusy && controller.animationDone,
                        onClick = controller::dismiss,
                        modifier = Modifier.testTag("ink-in-continue"),
                    ) { Text(strings.text(UiTextWorld.EXPLORE_INK_IN_CONTINUE)) }
                }
                if (undoFailed) {
                    Text(
                        strings.text(UiTextVisitEdit.DELETE_FAILED),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("ink-in-undo-error").semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}

@Composable
private fun SingleInkInAnimation(
    event: InkInEvent,
    systemReduced: Boolean,
    onComplete: () -> Unit,
) {
    val progress = remember(event.visitId) { Animatable(0f) }
    LaunchedEffect(event.visitId, systemReduced) {
        if (systemReduced) {
            progress.snapTo(1f)
            onComplete()
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 1_200))
            onComplete()
        }
    }
    InkInArtTile(
        event = event,
        showPostmark = progress.value >= 0.98f || systemReduced,
        progress = progress.value,
        reducedMotion = systemReduced,
    )
}

@Composable
private fun InkInArtTile(
    event: InkInEvent,
    showPostmark: Boolean,
    progress: Float,
    reducedMotion: Boolean,
) {
    val strings = LocalUiStrings.current
    val category = CollectibleCategory.fromPlaceCode(event.categoryCode)
    val postmark = if (showPostmark) Postmark(event.placeName, event.postmarkDate) else null
    val artState = if (progress < 0.05f && !reducedMotion) InkState.GHOST else InkState.INKED
    Column(
        modifier = Modifier.testTag("ink-in-art-tile"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PlaceArt(
            artKey = event.artKey,
            category = category,
            state = artState,
            size = 96.dp,
            postmark = postmark,
            progress = progress,
            reducedMotion = reducedMotion,
            contentDescription = strings.text(UiTextWorld.EXPLORE_INK_IN_ART, event.placeName),
            readyTestTag = "ink-in-art-${event.placeId}",
            plateBackground = true,
        )
        if (showPostmark) {
            Text(
                event.postmarkDate,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("ink-in-date-${event.placeId}"),
            )
        }
    }
}