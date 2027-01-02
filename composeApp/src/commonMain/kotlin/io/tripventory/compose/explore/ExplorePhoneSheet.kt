package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.lens.AroundMeResults
import io.tripventory.compose.explore.lens.AroundMeSession
import io.tripventory.compose.explore.lens.huntLensCounts

/**
 * Height of the phone map viewport. Deliberately independent of the selected place, so a tap never
 * moves the page. With the list open the map leaves room for about ten rows; peeking gives it the rest.
 */
internal fun phoneMapHeight(
    windowHeightDp: Float,
    listOpen: Boolean,
    denseRows: Boolean,
    largeText: Boolean,
    toolsOpen: Boolean,
    solarCard: Boolean,
): Dp {
    val height = when {
        toolsOpen -> 152f
        !listOpen -> (windowHeightDp - PHONE_PEEK_CHROME).coerceIn(248f, 900f)
        largeText -> 336f
        denseRows -> (windowHeightDp - PHONE_LIST_CHROME).coerceIn(150f, 340f)
        else -> 248f
    }
    // The sunrise card takes its own height from the map, so the sheet below stays in place.
    return if (solarCard && !toolsOpen) (height.dp - SOLAR_CARD_HEIGHT - 2.dp).coerceAtLeast(150.dp) else height.dp
}

/** Search row, counter row, gutters and bottom navigation around a peeking sheet. */
private const val PHONE_PEEK_CHROME = 236f

/** Includes map attribution and bottom navigation: real 844dp phone chrome needs 40dp more. */
private const val PHONE_LIST_CHROME = 688f

/** Below this height the place card would hide the marker it describes, so it opens over the list. */
private val FLOATING_PREVIEW_MIN_MAP = 340.dp

@Composable
internal fun PhoneExploreSheetLayout(
    phoneRows: Boolean,
    windowHeightDp: Float,
    viewModel: ExploreViewModel,
    uiState: ExploreUiState,
    countSourcesReady: Boolean,
    api: TravelDataApi,
    active: Boolean,
    onOpenEntity: (String) -> Unit,
    onRetryCatalogue: () -> Unit,
    onClearFilters: () -> Unit,
    filterBarVisible: Boolean,
    aroundMeSession: AroundMeSession?,
    onAroundMeRadiusChange: (Int) -> Unit,
    onOpenFlightMode: () -> Unit,
    onCloseFilters: () -> Unit,
    onOfflineRegionsDialogVisibilityChanged: (Boolean) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val dragThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    var dragAccumulatedPx by remember { mutableFloatStateOf(0f) }

    // An open filter panel would leave no room for the chosen place, so choosing one finishes filtering.
    val closeFilters by rememberUpdatedState(onCloseFilters)
    LaunchedEffect(uiState.selectedPlaceId) { if (uiState.selectedPlaceId != null) closeFilters() }

    val showList = uiState.mapHidden || uiState.sheetStop != ExploreSheetStop.PEEK
    val isExpandedList = uiState.mapHidden || uiState.sheetStop == ExploreSheetStop.FULL

    Column(
        modifier = Modifier.fillMaxWidth().testTag("explore-phone-sheet-host"),
        verticalArrangement = Arrangement.spacedBy(if (phoneRows) 4.dp else 6.dp),
    ) {
        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.FULL) {
            // Selecting a place must never change this height: the card covers content, it never moves it.
            val mapHeight = phoneMapHeight(
                windowHeightDp = windowHeightDp,
                listOpen = showList,
                denseRows = phoneRows,
                largeText = LocalDensity.current.fontScale >= 1.5f,
                toolsOpen = filterBarVisible || uiState.unescoBarVisible,
                solarCard = aroundMeSession?.locationResolved == true,
            )
            ExploreInteractiveMapPane(
                viewModel = viewModel,
                uiState = uiState,
                api = api,
                active = active,
                onOpenEntity = onOpenEntity,
                aroundMeSession = aroundMeSession,
                onOpenFlightMode = onOpenFlightMode,
                // Drawn above the sheet, because the place card may hang over the list.
                modifier = Modifier.fillMaxWidth().zIndex(1f),
                previewBelowMap = showList && mapHeight < FLOATING_PREVIEW_MIN_MAP,
                fixedViewportHeight = mapHeight,
                onOfflineRegionsDialogVisibilityChanged = onOfflineRegionsDialogVisibilityChanged,
            )
        }

        val sheetModifier = if (uiState.mapHidden) {
            Modifier.fillMaxWidth().testTag("explore-full-list-mode")
        } else {
            Modifier.fillMaxWidth()
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
            modifier = sheetModifier,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta -> dragAccumulatedPx += delta },
                            onDragStarted = { dragAccumulatedPx = 0f },
                            onDragStopped = {
                                val nextStop = when {
                                    dragAccumulatedPx <= -dragThresholdPx -> when (uiState.sheetStop) {
                                        ExploreSheetStop.PEEK -> ExploreSheetStop.HALF
                                        ExploreSheetStop.HALF, ExploreSheetStop.FULL -> ExploreSheetStop.FULL
                                    }
                                    dragAccumulatedPx >= dragThresholdPx -> when (uiState.sheetStop) {
                                        ExploreSheetStop.FULL -> ExploreSheetStop.HALF
                                        ExploreSheetStop.HALF, ExploreSheetStop.PEEK -> ExploreSheetStop.PEEK
                                    }
                                    else -> uiState.sheetStop
                                }
                                if (nextStop != uiState.sheetStop) {
                                    focusManager.clearFocus(force = true)
                                    viewModel.setSheetStop(nextStop)
                                }
                                dragAccumulatedPx = 0f
                            },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!uiState.mapHidden) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(width = 36.dp, height = 4.dp)
                                .background(
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    RoundedCornerShape(2.dp),
                                )
                                .testTag("explore-sheet-handle")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ExploreCounterLine(
                            narrow = phoneRows,
                            countSourcesReady = countSourcesReady,
                            nearbyScope = aroundMeSession != null,
                            counts = when {
                                uiState.isGlobalListScope -> uiState.viewportResult.counts
                                uiState.huntLensActive -> huntLensCounts(uiState.viewportResult)
                                uiState.showUnmapped -> uiState.viewportResult.unmappedCounts
                                else -> uiState.viewportResult.mappedCounts
                            },
                            unmappedCount = uiState.viewportResult.unmappedCounts.total,
                            isGlobalScope = uiState.isGlobalListScope || uiState.showUnmapped || uiState.huntLensActive,
                            stateKnown = uiState.stateKnown,
                            statusFilterPending = uiState.statusFilterPending,
                            showingUnmapped = uiState.showUnmapped,
                            onToggleUnmapped = { viewModel.setShowUnmapped(!uiState.showUnmapped) },
                            modifier = Modifier.weight(1f),
                            showBulkSelect = showList && !uiState.stateSnapshot.editionMismatch,
                            compactBulkSelect = true,
                            showInfo = uiState.mapHidden,
                        )
                        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.PEEK) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    val target = if (uiState.sheetStop == ExploreSheetStop.FULL) {
                                        ExploreSheetStop.HALF
                                    } else {
                                        ExploreSheetStop.PEEK
                                    }
                                    viewModel.setSheetStop(target)
                                },
                                modifier = Modifier.size(48.dp).testTag("explore-sheet-collapse"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = strings.text(UiTextWorld.EXPLORE_SHEET_COLLAPSE),
                                )
                            }
                        }
                        if (!uiState.mapHidden && uiState.sheetStop != ExploreSheetStop.FULL) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    val target = if (uiState.sheetStop == ExploreSheetStop.PEEK) {
                                        ExploreSheetStop.HALF
                                    } else {
                                        ExploreSheetStop.FULL
                                    }
                                    viewModel.setSheetStop(target)
                                },
                                modifier = Modifier.size(48.dp).testTag("explore-sheet-expand"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowUp,
                                    contentDescription = strings.text(UiTextWorld.EXPLORE_SHEET_EXPAND),
                                )
                            }
                        }
                    }
                }

                if (showList) {
                    val aroundSession = aroundMeSession
                    if (aroundSession != null) {
                        AroundMeResults(
                            session = aroundSession,
                            index = uiState.catalogue?.index,
                            filter = uiState.query.filter,
                            state = uiState.effectiveExploreState,
                            stateKnown = uiState.stateKnown,
                            onRadiusChange = onAroundMeRadiusChange,
                            onSelectPlace = viewModel::selectPlaceAndCenter,
                            onOpenPlace = onOpenEntity,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isExpandedList) (windowHeightDp - 176f).coerceAtLeast(500f).dp else 510.dp),
                        )
                    } else {
                        ExploreSynchronizedList(
                            phoneRows = phoneRows,
                            uiState = uiState,
                            viewModel = viewModel,
                            onOpenEntity = onOpenEntity,
                            onRetryCatalogue = onRetryCatalogue,
                            onClearFilters = onClearFilters,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isExpandedList) (windowHeightDp - 176f).coerceAtLeast(500f).dp else 510.dp),
                        )
                    }
                }
            }
        }
    }
}
