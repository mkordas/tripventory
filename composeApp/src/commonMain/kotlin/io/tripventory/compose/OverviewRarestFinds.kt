package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.explore.entityKindLabel
import io.tripventory.compose.explore.UnescoKindLabel
import io.tripventory.compose.explore.unescoKind
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.api.RarestFindsCacheDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlin.time.Clock

internal const val OVERVIEW_RARITY_ITEM_KEY = "overview-rarity-vault"

internal data class OverviewRarityAnchor(
    val root: String,
    val index: Int,
    val offset: Int,
    val owner: OfflineReadCache,
    val stamp: PrivateReadRevocations,
    val userScrollEpoch: Long = 0L,
) {
    fun currentFor(cache: OfflineReadCache): Boolean =
        owner === cache && !cache.privateReadDenied(OfflineReadCache.KEY_RAREST_FINDS) &&
            stamp.currentFor(cache.privateReadRevocations.value, OfflineReadCache.KEY_RAREST_FINDS)
}

internal data class OverviewRarityScrollPosition(val index: Int, val offset: Int)

internal data class OverviewRarityFrame(val index: Int, val offset: Int, val size: Int, val viewportStart: Int, val viewportEnd: Int)

/** A browser semantics rebind must observe an unchanged real shelf placement on both subsequent frames.
 * It never authorizes a scroll; an automatic reflow can retire movement while the visible shelf is already correct. */
internal suspend fun settledOverviewRarityFrame(
    current: () -> Boolean,
    frame: () -> OverviewRarityFrame?,
    nextFrame: suspend () -> Unit,
): OverviewRarityFrame? {
    if (!current()) return null
    val initial = frame() ?: return null
    repeat(2) {
        nextFrame()
        currentCoroutineContext().ensureActive()
        if (!current() || frame() != initial) return null
    }
    return initial
}

/** Retry only the passive frame observation; the caller owns the deadline and no scroll is performed. */
internal suspend fun awaitSettledOverviewRarityFrame(
    active: () -> Boolean,
    frame: () -> OverviewRarityFrame?,
    nextFrame: suspend () -> Unit,
): OverviewRarityFrame? {
    while (active()) {
        settledOverviewRarityFrame(active, frame, nextFrame)?.let { return it }
        if (!active()) return null
        nextFrame()
        currentCoroutineContext().ensureActive()
    }
    return null
}

/** Compose Web 1.13 preserves a DOM scroll offset that differs from its last
 * applied value, pending the browser/AT scroll event. A detached/re-attached
 * scroller can reset to zero without that event even when the canvas is framed.
 * Only for that confirmed mismatch, publish two real small Compose scroll
 * changes, with a frame between them; never write the accessibility DOM. */
internal suspend fun refreshOverviewRarityScrollMirror(
    current: () -> Boolean,
    frame: () -> OverviewRarityFrame?,
    position: () -> OverviewRarityScrollPosition,
    mirrorNeedsRefresh: (OverviewRarityFrame) -> Boolean?,
    pulsePx: Float,
    move: suspend (Float) -> Float,
    nextFrame: suspend () -> Unit,
): Boolean {
    val before = settledOverviewRarityFrame(current, frame, nextFrame) ?: return false
    val mismatch = mirrorNeedsRefresh(before)
    if (mismatch == false) return true
    if (mismatch != true) return false
    if (!current() || !pulsePx.isFinite() || pulsePx <= 0f) return false
    // Move the shelf toward the middle so the tiny accessibility refresh never
    // deliberately clips a correctly restored item.
    val direction = if (before.offset + before.size / 2f >=
        (before.viewportStart + before.viewportEnd) / 2f) 1f else -1f
    val consumed = move(direction * pulsePx)
    if (consumed == 0f) return false
    val moved = position()
    val movedFrame = frame()
    repeat(2) {
        nextFrame()
        currentCoroutineContext().ensureActive()
        if (!current() || position() != moved || frame() != movedFrame) return false
    }
    move(-consumed)
    val restored = settledOverviewRarityFrame(current, frame, nextFrame) ?: return false
    return restored == before && mirrorNeedsRefresh(restored) == false
}

/** Compose Web 1.13 clears its native scroll-offset bookkeeping when ScrollBy
 * semantics is removed. Re-enable in finally, and only after a bounded confirmed
 * mismatch: preserving the LazyListState avoids replacing the whole accessibility tree.
 * No DOM write, pointer synthesis, or scroll movement is performed here. */
internal suspend fun resetOverviewMirrorScrollRange(
    current: () -> Boolean,
    scrollActive: () -> Boolean?,
    setEnabled: (Boolean) -> Unit,
    nextFrame: suspend () -> Unit,
): Boolean {
    if (!current() || scrollActive() != true) return false
    setEnabled(false)
    try {
        repeat(3) {
            nextFrame()
            currentCoroutineContext().ensureActive()
            if (!current()) return false
            if (scrollActive() == false) return true
        }
        return false
    } finally {
        setEnabled(true)
    }
}

/** A missing or still mounting accessibility shelf is not proof of alignment.
 * Observe real frames until a stable aligned mirror is witnessed; allow at most
 * two corrective pulses during an owner/route/gesture-bound return. */
internal suspend fun settleOverviewRarityScrollMirror(
    current: () -> Boolean,
    frame: () -> OverviewRarityFrame?,
    position: () -> OverviewRarityScrollPosition,
    mirrorNeedsRefresh: (OverviewRarityFrame) -> Boolean?,
    pulsePx: Float,
    move: suspend (Float) -> Float,
    nextFrame: suspend () -> Unit,
    resetRange: suspend () -> Boolean = { false },
): Boolean {
    var aligned = 0
    var resetAttempted = false
    var pulses = 0
    while (current()) {
        val observed = settledOverviewRarityFrame(current, frame, nextFrame)
        when (observed?.let(mirrorNeedsRefresh)) {
            false -> if (++aligned >= 8) return true
            true -> {
                aligned = 0
                if (!resetAttempted) {
                    resetAttempted = true
                    if (resetRange()) {
                        nextFrame()
                        continue
                    }
                }
                if (++pulses > 2) return false
                refreshOverviewRarityScrollMirror(current, frame, position, mirrorNeedsRefresh, pulsePx, move, nextFrame)
            }
            null -> aligned = 0
        }
        if (!current()) return false
        nextFrame()
        currentCoroutineContext().ensureActive()
    }
    return false
}

private fun LazyListState.framedOverviewRarity(): OverviewRarityFrame? {
    if (isScrollInProgress) return null
    val layout = layoutInfo
    val shelf = layout.visibleItemsInfo.firstOrNull { it.key == OVERVIEW_RARITY_ITEM_KEY } ?: return null
    if (overviewRarityClipped(shelf.offset, shelf.size, layout.viewportStartOffset, layout.viewportEndOffset)) return null
    return OverviewRarityFrame(shelf.index, shelf.offset, shelf.size, layout.viewportStartOffset, layout.viewportEndOffset)
}

internal fun mayRestoreOverviewRarity(
    current: Boolean,
    scrolling: Boolean,
    expected: OverviewRarityScrollPosition?,
    actual: OverviewRarityScrollPosition,
): Boolean = current && !scrolling && (expected == null || expected == actual)

internal fun mayOpenOverviewRarity(currentOwnerRoute: Boolean, denied: Boolean, rootVisible: Boolean, stampCurrent: Boolean): Boolean =
    currentOwnerRoute && !denied && rootVisible && stampCurrent

internal fun LazyListState.captureOverviewRarityAnchor(root: String, cache: OfflineReadCache, stamp: PrivateReadRevocations,
    userScrollEpoch: Long): OverviewRarityAnchor? =
    layoutInfo.visibleItemsInfo.firstOrNull { it.key == OVERVIEW_RARITY_ITEM_KEY }
        ?.let { OverviewRarityAnchor(root, it.index, it.offset, cache, stamp, userScrollEpoch) }

/** The current pane can change while away. Keep the saved visual offset when it fits; otherwise
 * keep a whole small shelf visible, or a full pane within a taller shelf. */
internal fun overviewRarityOffset(saved: Int, viewportStart: Int, viewportEnd: Int, itemSize: Int): Int {
    val endOffset = viewportEnd - itemSize
    return saved.coerceIn(minOf(viewportStart, endOffset), maxOf(viewportStart, endOffset))
}

internal fun overviewRarityClipped(offset: Int, size: Int, start: Int, end: Int): Boolean =
    size <= 0 || end <= start || overviewRarityOffset(offset, start, end, size) != offset

/** A browser Forward may retain the inert anchor while its payload is loading.
 * It may not act until canAcknowledge observes the same authorized shelf and item. */
internal fun mayRearmOverviewRarity(previousOverview: Boolean, sameRoot: Boolean, currentOwnerStamp: Boolean,
    sameGesture: Boolean): Boolean = previousOverview && sameRoot && currentOwnerStamp && sameGesture

/** Rearming an inert location must not authorize movement or render a stale payload.
 * Recheck the live receipt and exact target when the returning shelf actually mounts. */
internal fun mayAcknowledgeOverviewRarity(ownerAndRouteCurrent: Boolean, shelfVisible: Boolean,
    ownerStampCurrent: Boolean, payloadCurrent: Boolean, exactRootPresent: Boolean): Boolean =
    ownerAndRouteCurrent && shelfVisible && ownerStampCurrent && payloadCurrent && exactRootPresent

private enum class RarityLayoutReadiness { WAITING, READY, RETIRED }

/** First real mounted layout, not the detached LazyListState's previous geometry. A live user
 * gesture retires this return, even if its scroll finished before the next layout frame. */
internal suspend fun awaitOverviewRarityLayout(
    ready: () -> Boolean,
    current: () -> Boolean,
    nextFrame: suspend () -> Unit = {},
): Boolean = withTimeoutOrNull(4_000L) {
    // The first attached layout can still carry the previous dashboard's
    // ready flag. Let the returning route publish its loading state before
    // committing the one-shot restoration to that placement.
    var confirmed = false
    while (!confirmed) {
        val state = snapshotFlow {
            when {
                !current() -> RarityLayoutReadiness.RETIRED
                ready() -> RarityLayoutReadiness.READY
                else -> RarityLayoutReadiness.WAITING
            }
        }.first { it != RarityLayoutReadiness.WAITING }
        if (state == RarityLayoutReadiness.RETIRED) return@withTimeoutOrNull false
        repeat(2) {
            nextFrame()
            if (!current()) return@withTimeoutOrNull false
        }
        confirmed = ready()
    }
    true
} == true

/** A loading predecessor suspends restoration within the caller's existing
 * deadline. Loss of the anchor or movement by another actor retires it. */
internal suspend fun awaitOverviewRarityDrift(
    allowed: () -> Boolean,
    ready: () -> Boolean,
    framed: () -> Boolean,
): Boolean = snapshotFlow {
    when {
        !allowed() -> false
        ready() && !framed() -> true
        else -> null
    }
}.first { it != null } == true && allowed() && ready()

/** Browser Back and the explicit Overview link restore the real trophy item, not an earlier
 * large card whose height may have changed while the detail route was open. */
internal suspend fun LazyListState.restoreOverviewRarityAnchor(
    anchor: OverviewRarityAnchor,
    current: () -> Boolean,
    onFramed: suspend () -> Unit = {},
    ready: () -> Boolean = { true },
) {
    fun position() = OverviewRarityScrollPosition(firstVisibleItemIndex, firstVisibleItemScrollOffset)
    // The caller has witnessed the current mounted layout. Only movements AFTER it are
    // relevant; automatic remeasurement while attaching the returning list is not user input.
    var expected = position()
    fun allowed() = mayRestoreOverviewRarity(current(), isScrollInProgress, expected, position())
    suspend fun move(index: Int, offset: Int = 0): Boolean {
        currentCoroutineContext().ensureActive()
        if (!allowed() || !ready()) return false
        scrollToItem(index, offset)
        // Reattachment and our own move can remeasure until the next real frame.
        // Capture the resulting position only then, without mistaking it for user intent.
        withFrameNanos { }
        currentCoroutineContext().ensureActive()
        if (!current() || isScrollInProgress) return false
        expected = position()
        return awaitOverviewRarityDrift(::allowed, ready) { false }
    }
    fun shelf() = layoutInfo.visibleItemsInfo.firstOrNull { it.key == OVERVIEW_RARITY_ITEM_KEY }
    fun framed(): Boolean {
        val frame = layoutInfo
        val visible = frame.visibleItemsInfo.firstOrNull { it.key == OVERVIEW_RARITY_ITEM_KEY } ?: return false
        return !overviewRarityClipped(visible.offset, visible.size, frame.viewportStartOffset, frame.viewportEndOffset)
    }
    suspend fun restoreVisible(): Boolean {
        val frame = layoutInfo
        val visible = frame.visibleItemsInfo.firstOrNull { it.key == OVERVIEW_RARITY_ITEM_KEY } ?: return false
        val offset = overviewRarityOffset(anchor.offset, frame.viewportStartOffset, frame.viewportEndOffset, visible.size)
        if (visible.offset != offset && !move(visible.index, -offset)) return false
        return allowed() && framed()
    }
    suspend fun findAndFrame(near: Int): Boolean {
        if (!allowed()) return false
        val old = position()
        if (restoreVisible()) return true
        for (index in listOf(near, near - 1, near + 1, near - 2, near + 2).distinct()) {
            if (!allowed()) return false
            if (index !in 0 until layoutInfo.totalItemsCount) continue
            if (!move(index)) return false
            if (restoreVisible()) return true
        }
        // Never leave an unrelated item at an old index in place of the real shelf.
        if (allowed()) move(old.index.coerceIn(0, (layoutInfo.totalItemsCount - 1).coerceAtLeast(0)), old.offset)
        return false
    }
    if (!findAndFrame(anchor.index)) return
    // The browser accessibility mirror may still have the initial attached coordinates
    // after a programmatic lazy-list relocation. Rebind the shelf only after the actual
    // restored layout has painted, and only while this round trip remains current.
    suspend fun acknowledgeFrame() {
        if (current() && !isScrollInProgress && framed()) onFramed()
    }
    acknowledgeFrame()
    var lastIndex = shelf()?.index ?: return
    // A stable first item/offset does not guarantee a stable shelf after a later
    // atlas reflow. Observe clipping only inside the caller's existing budget.
    // A real gesture, ownership loss, or unrelated movement still retires it.
    while (allowed()) {
        if (!awaitOverviewRarityDrift(::allowed, ready, ::framed)) return
        if (!findAndFrame(lastIndex)) return
        acknowledgeFrame()
        lastIndex = shelf()?.index ?: return
    }
}

internal fun overviewRarityScrollKey(key: Key, type: KeyEventType): Boolean =
    type == KeyEventType.KeyDown && key in setOf(Key.DirectionUp, Key.DirectionDown, Key.PageUp, Key.PageDown,
        Key.MoveHome, Key.MoveEnd, Key.Spacebar, Key.Tab)

internal class OverviewRarityNavigation(val open: (String) -> Unit, val listModifier: Modifier, val scrollEnabled: Boolean)

/** A captured anchor belongs to one account/cache and one detail round trip. Consume it
 * on return, never on a later refresh/regrant, and do not interrupt a current user scroll. */
@Composable
internal fun rememberOverviewRarityNavigation(
    accountNamespace: String,
    readCache: OfflineReadCache,
    routeState: State<AppRoute>,
    list: LazyListState,
    shelfVisible: Boolean,
    state: RarestFindsState,
    navigate: (AppRoute) -> Unit,
    predecessorsReady: Boolean = true,
): OverviewRarityNavigation {
    val route = routeState.value
    var anchor by remember(accountNamespace, readCache) { mutableStateOf<OverviewRarityAnchor?>(null) }
    var forwardAnchor by remember(accountNamespace, readCache) { mutableStateOf<OverviewRarityAnchor?>(null) }
    var previousRoute by remember(accountNamespace, readCache) { mutableStateOf(route) }
    val ownerActive = remember(accountNamespace, readCache) { mutableStateOf(true) }
    DisposableEffect(accountNamespace, readCache) {
        ownerActive.value = true
        onDispose { ownerActive.value = false }
    }
    val visibleNow by rememberUpdatedState(shelfVisible)
    val findsNow by rememberUpdatedState(state)
    val readyNow by rememberUpdatedState(predecessorsReady)
    val positioned = remember(route, list) { mutableStateOf(false) }
    val scrollEnabled = remember(route, list) { mutableStateOf(true) }
    val userScrollEpoch = remember(accountNamespace, readCache) { mutableLongStateOf(0L) }
    val density = LocalDensity.current.density
    val listModifier = if (route != AppRoute.Overview) Modifier else Modifier
        .pointerInput(route, list, userScrollEpoch) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (routeState.value == AppRoute.Overview && (event.type == PointerEventType.Scroll || event.type == PointerEventType.Press ||
                            event.changes.any { it.pressed && it.positionChanged() })) {
                        userScrollEpoch.longValue++
                    }
                }
            }
        }
        .onPreviewKeyEvent { event ->
            if (routeState.value == AppRoute.Overview && overviewRarityScrollKey(event.key, event.type)) userScrollEpoch.longValue++
            false // Observe actual scroll or focus intent without consuming normal keyboard navigation.
        }
        .onGloballyPositioned { coordinates ->
            if (routeState.value == route && coordinates.isAttached &&
                coordinates.size.width > 0 && coordinates.size.height > 0) positioned.value = true
        }
    fun onOverview(): Boolean = routeState.value == AppRoute.Overview &&
        platformRouteHash().let { it.isBlank() || AppRoutes.parse(it) == AppRoute.Overview }
    fun canAcknowledge(captured: OverviewRarityAnchor): Boolean = mayAcknowledgeOverviewRarity(
        ownerActive.value && onOverview(), visibleNow, captured.currentFor(readCache),
        findsNow.payloadCurrent(readCache), findsNow.cached?.result?.items?.any { it.geoEntityId == captured.root } == true,
    )
    fun canRestore(captured: OverviewRarityAnchor): Boolean = readyNow && canAcknowledge(captured)
    LaunchedEffect(route, list, readCache) {
        val departedOverview = previousRoute == AppRoute.Overview
        previousRoute = route
        if (route != AppRoute.Overview) {
            val root = (route as? AppRoute.EntityCard)?.overviewRoot
            if (anchor?.root != root) anchor = null
            val previous = forwardAnchor
            forwardAnchor = null
            if (anchor == null && previous != null && mayRearmOverviewRarity(
                    departedOverview, root == previous.root,
                    ownerActive.value && previous.currentFor(readCache),
                    userScrollEpoch.longValue == previous.userScrollEpoch)) {
                anchor = previous
            }
            return@LaunchedEffect
        }
        val captured = anchor ?: return@LaunchedEffect
        if (route == AppRoute.Overview) {
            anchor = null
            // Compare with the pre-navigation gesture epoch, not the later effect start.
            // A user wheel immediately after Back must still retire this restoration.
            fun active() = ownerActive.value && onOverview() && captured.currentFor(readCache) &&
                userScrollEpoch.longValue == captured.userScrollEpoch
            fun current() = active() && canRestore(captured)
            fun currentShelf() = active() && positioned.value && canAcknowledge(captured)
            // Retain the inert, exact round-trip witness even if a predecessor's
            // receipt is temporarily loading. Forward rearm still requires the
            // same root, account, revocation stamp and gesture epoch. The live
            // payload remains required before moving or acknowledging the shelf.
            if (active()) forwardAnchor = captured
            // A returning dashboard can mount before the authorized shelf is
            // composed. Wait for its data as well as layout, but retire on any
            // gesture, route change or revocation, including revoke/regrant.
            if (awaitOverviewRarityLayout({
                    positioned.value && list.layoutInfo.totalItemsCount > 0 &&
                        !list.isScrollInProgress && canRestore(captured)
                }, ::active, { withFrameNanos { } }) && current()) {
                withTimeoutOrNull(900L) {
                    list.restoreOverviewRarityAnchor(captured, ::currentShelf, ready = { readyNow })
                }
            }
            // The canvas can be correctly restored even if the native accessibility
            // mirror resets its scroll origin. Observe the actual geometry, then
            // use Compose scrolling itself (not private DOM mutation) to refresh it.
            if (platformNeedsOverviewSemanticsRebind()) withTimeoutOrNull(2_500L) {
                settleOverviewRarityScrollMirror(
                        current = ::active,
                        frame = { if (currentShelf()) list.framedOverviewRarity() else null },
                        position = { OverviewRarityScrollPosition(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) },
                        mirrorNeedsRefresh = {
                            platformOverviewMirrorNeedsRefresh(
                                ((it.offset - it.viewportStart) / density).toDouble(),
                                (it.size / density).toDouble(),
                            )
                        },
                        pulsePx = 2f * density,
                        move = { if (currentShelf()) list.scrollBy(it) else 0f },
                        nextFrame = { withFrameNanos { } },
                        resetRange = {
                            if (!currentShelf()) false else withTimeoutOrNull(250L) {
                                resetOverviewMirrorScrollRange(
                                    current = ::active,
                                    scrollActive = ::platformOverviewMirrorScrollActive,
                                    setEnabled = { scrollEnabled.value = it },
                                    nextFrame = { withFrameNanos { } },
                                )
                            } == true
                        },
                    )
            }
        }
    }
    val rendered = state
    val open: (String) -> Unit = open@{ root ->
        val stamp = rendered.cachedStamp ?: return@open
        if (!mayOpenOverviewRarity(ownerActive.value && onOverview(),
                readCache.privateReadDenied(OfflineReadCache.KEY_RAREST_FINDS),
                visibleNow && rendered.cached?.result?.items?.any { it.geoEntityId == root } == true &&
                    findsNow.payloadCurrent(readCache) && findsNow.cached?.result?.items?.any { it.geoEntityId == root } == true,
                rendered.payloadCurrent(readCache))) return@open
        // Navigation is valid even if the lazy anchor moved out of the composed region.
        forwardAnchor = null
        anchor = list.captureOverviewRarityAnchor(root, readCache, stamp, userScrollEpoch.longValue)
        navigate(AppRoute.EntityCard(root, overviewRoot = root))
    }
    return OverviewRarityNavigation(open, listModifier, scrollEnabled.value)
}

internal typealias RarestFindsCache = RarestFindsCacheDto

internal data class RarestFindsState(
    val cached: RarestFindsCache? = null,
    val fresh: Boolean = false,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val cachedOwner: OfflineReadCache? = null,
    val cachedStamp: PrivateReadRevocations? = null,
) {
    fun payloadCurrent(cache: OfflineReadCache, observed: PrivateReadRevocations = cache.privateReadRevocations.value): Boolean {
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val stamp = cachedStamp ?: return false
        return cached != null && cachedOwner === cache && !cache.privateReadDenied(key) &&
            stamp.currentFor(observed, key) && stamp.currentFor(cache.privateReadRevocations.value, key)
    }

    fun visibleFor(cache: OfflineReadCache, observed: PrivateReadRevocations = cache.privateReadRevocations.value): RarestFindsState =
        if (cache.privateReadDenied(OfflineReadCache.KEY_RAREST_FINDS) || (cached != null && !payloadCurrent(cache, observed)))
            RarestFindsState(loading = false, failed = true) else this
}

internal fun stampedRarestFinds(cache: OfflineReadCache, value: RarestFindsCache, stamp: PrivateReadRevocations, fresh: Boolean): RarestFindsState? =
    RarestFindsState(cached = value, fresh = fresh, loading = !fresh, cachedOwner = cache, cachedStamp = stamp)
        .takeIf { it.payloadCurrent(cache) }

/** A cold authorized copy can seed a new owner. A revoked in-process cache must not
 * relabel an unversioned older disk payload with the new authorization stamp. */
internal fun loadRarestFindsCache(cache: OfflineReadCache, languageTag: String): RarestFindsState? {
    val key = OfflineReadCache.KEY_RAREST_FINDS
    val stamp = cache.privateReadRevocations.value
    if (stamp.accountEpoch != 0L || key in stamp.scopes || cache.privateReadDenied(key)) return null
    val cached = cache.load(key, RarestFindsCache.serializer())?.takeIf { it.language == languageTag } ?: return null
    return stampedRarestFinds(cache, cached, stamp, fresh = false)
}

/** A durable refusal survives route, language, refresh and connectivity changes. */
internal class RarestFindsRetryGate(initialGeneration: Int) {
    private var consumed = initialGeneration
    fun mayRead(denied: Boolean, generation: Int): Boolean {
        val explicit = generation > consumed
        if (explicit) consumed = generation
        return !denied || explicit
    }
}

/** Hoisted above the lazy list: scrolling, changing the recap year or recomposition never reloads this lifetime shelf. */
@Composable
internal fun rememberRarestFinds(
    api: TravelDataApi,
    readCache: OfflineReadCache,
    accountNamespace: String,
    languageTag: String,
    enabled: Boolean,
    refreshKey: Any?,
    retryGeneration: Int,
): RarestFindsState {
    val key = OfflineReadCache.KEY_RAREST_FINDS
    val denied by readCache.privateReadDenials.collectAsState()
    val revocations by readCache.privateReadRevocations.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    var state by remember(api, accountNamespace, languageTag, readCache) { mutableStateOf(RarestFindsState()) }
    val retryGate = remember(readCache, accountNamespace) { RarestFindsRetryGate(retryGeneration) }
    // Observe revocations synchronously in rendering, but do not make a refusal
    // itself start another automatic request.
    LaunchedEffect(api, readCache, accountNamespace, languageTag, enabled, refreshKey, disconnected, retryGeneration) {
        if (!enabled) return@LaunchedEffect
        val initial = readCache.privateReadRevocations.value
        val cached = state.takeIf { it.payloadCurrent(readCache) } ?: loadRarestFindsCache(readCache, languageTag)
        if (disconnected) {
            state = cached?.copy(fresh = false, loading = false, failed = false)
                ?: RarestFindsState(loading = false, failed = true)
            return@LaunchedEffect
        }
        if (!retryGate.mayRead(readCache.privateReadDenied(key), retryGeneration)) {
            state = RarestFindsState(loading = false, failed = true)
            return@LaunchedEffect
        }
        state = cached?.copy(fresh = false, loading = true, failed = false) ?: RarestFindsState()
        val attempt = readCache.beginPrivateRead(key)
        fun current() = readCache.currentPrivateRead(key, attempt) &&
            initial.currentFor(readCache.privateReadRevocations.value, key)
        val response = cancellableRunCatching { api.rarestFinds() }
        val rejected = isAuthoritativeDenial(response.exceptionOrNull())
        if (rejected) {
            withContext(NonCancellable) {
                if (current()) readCache.resolvePrivateRead(key, attempt, false, listOf(key))
            }
            currentCoroutineContext().ensureActive()
            if (readCache.currentPrivateRead(key, attempt))
                state = RarestFindsState(loading = false, failed = true)
            return@LaunchedEffect
        }
        currentCoroutineContext().ensureActive()
        if (!current()) return@LaunchedEffect
        val fresh = response.getOrNull()
        if (fresh != null) {
            val next = RarestFindsCache(languageTag, Clock.System.now().toString(), fresh)
            val granted = readCache.grantRarestFinds(attempt, next, ::current)
            currentCoroutineContext().ensureActive()
            if (!current()) return@LaunchedEffect
            if (!granted || readCache.privateReadDenied(key)) {
                state = RarestFindsState(loading = false, failed = true)
                return@LaunchedEffect
            }
            val stamp = readCache.privateReadRevocations.value
            val projection = stampedRarestFinds(readCache, next, stamp, fresh = true)
            if (current()) state = projection ?: RarestFindsState(loading = false, failed = true)
        } else {
            state = cached?.takeIf { it.payloadCurrent(readCache) }?.copy(fresh = false, loading = false, failed = true)
                ?: RarestFindsState(loading = false, failed = true)
        }
    }
    return if (key in denied) RarestFindsState(loading = false, failed = true) else state.visibleFor(readCache, revocations)
}

@Composable
internal fun OverviewRarestFindsBand(
    state: RarestFindsState,
    pendingEdits: Boolean,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit
) {
    val strings = LocalUiStrings.current
    val disconnected = OfflineMode.disconnected.collectAsState().value
    val focus = LocalFocusManager.current
    val finds = state.cached?.result?.items.orEmpty()
    // A verified empty collection is not a reason to take up space. An unknown result is not a verified empty collection.
    if (finds.isEmpty() && !state.failed && (!state.loading || state.cached != null)) return
    Column(
        modifier = Modifier.fillMaxWidth().testTag(OverviewSection.RARITY_VAULT_PREVIEW.bandTestTag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(strings.text(UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (finds.isNotEmpty()) {
            if (!state.fresh) {
                state.cached?.let {
                    Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_INCOMPLETE, strings.date(it.fetchedAt)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (pendingEdits) {
                Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_PENDING), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale
                // A gallery of three trophies stays a full row on wide screens and a full-width list on phones.
                // Keep enough text width for localized names, UNESCO labels and evidence.
                val columns = when {
                    scale > 1.3f -> 1
                    maxWidth >= 840.dp && finds.size == 3 -> 3
                    maxWidth >= 580.dp && finds.size >= 2 && finds.size % 2 == 0 -> 2
                    else -> 1
                }
                val stackedArtwork = maxWidth < 280.dp || scale > 1.5f
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    finds.chunked(columns).forEach { group ->
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            group.forEach { find ->
                                key(find.geoEntityId) {
                                    RarestFindTile(find, Modifier.weight(1f).fillMaxHeight(), stackedArtwork = stackedArtwork, onOpen = onOpen)
                                }
                            }
                            repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        } else if (state.loading) {
            LoadingState(tag = "overview-rarest-finds-loading")
        } else {
            Text(
                strings.text(if (disconnected) UiText.STATE_NO_COPY else UiTextWorld.OVERVIEW_RARITY_VAULT_UNAVAILABLE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (state.failed && !disconnected) {
            TextButton(onClick = { focus.clearFocus(force = true); onRetry() },
                modifier = Modifier.testTag("overview-rarest-finds-retry")) {
                Text(strings.text(UiTextEntity.RETRY))
            }
        }
    }
}

@Composable
private fun RarestFindTile(find: RarestFindDto, modifier: Modifier, stackedArtwork: Boolean, onOpen: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    Surface(
        onClick = {
            focusManager.clearFocus(force = true)
            onOpen(find.geoEntityId)
        },
        modifier = modifier.testTag("overview-rarest-find-${find.geoEntityId}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, find.tier.accent().copy(alpha = 0.22f))
    ) {
        if (!stackedArtwork) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RarestFindArtwork(find)
                Column(Modifier.weight(1f)) { RarestFindText(find) }
                Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RarestFindArtwork(find)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                RarestFindText(find)
            }
        }
    }
}

@Composable
private fun RarestFindArtwork(find: RarestFindDto) {
    Box(
        Modifier.size(64.dp).background(find.tier.accent().copy(alpha = 0.09f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center
    ) {
        when (find.kind) {
            RarestFindKind.COUNTRY -> {
                // Flag artwork is a fixed-size glyph, not body text; keep the full flag at large text settings.
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                    CountryFlag(
                        CountryItemDto(find.geoEntityId, find.name, mapKey = find.flagMapKey.orEmpty(),
                            flagEmoji = find.flagEmoji, flagAssetKey = find.flagAssetKey, visited = true),
                        Modifier.size(52.dp, 40.dp), emojiSize = 30.sp
                    )
                }
            }
            RarestFindKind.AIRPORT -> Icon(StatIcons.FlightTakeoff, contentDescription = null,
                tint = find.tier.accent(), modifier = Modifier.size(36.dp))
            RarestFindKind.SIGHT -> PlaceArt(
                artKey = find.artKey,
                category = CollectibleCategory.fromPlaceCode(find.categoryCode) ?: CollectibleCategory.LANDMARK,
                state = InkState.INKED, size = 60.dp
            )
        }
    }
}

@Composable
private fun RarestFindText(find: RarestFindDto) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(listOfNotNull(find.airportCode, find.name).distinct().joinToString(" · "),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (find.kind == RarestFindKind.SIGHT) {
            Text(entityKindLabel("ATTRACTION", find.categoryCode, strings),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val heritageKind = unescoKind(find.unescoKind)
        if (heritageKind != null) UnescoKindLabel(heritageKind)
        else if (find.isUnesco) Text("UNESCO", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RarityBadge(find.tier)
            if (find.kind == RarestFindKind.AIRPORT) {
                airportCountryLabel(find)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (find.airportExplanation.isEstimatedRarityExplanation()) AirportEstimateLabel()
        if (find.vaulted) GoldenCrest()
        rarityEvidence(find, strings).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun airportCountryLabel(find: RarestFindDto): String? =
    find.airportCountryName?.trim()?.takeIf { it.isNotEmpty() }

/** Localized evidence from the very facts used by the server's canonical rarity evaluator. */
internal fun rarityEvidence(find: RarestFindDto, strings: UiStrings): List<String> = buildList {
    when (find.kind) {
        RarestFindKind.COUNTRY -> find.annualVolume?.let { add(strings.visitorsLine(it)) }
        RarestFindKind.AIRPORT -> Unit
        RarestFindKind.SIGHT -> {
            find.annualVolume?.let { count ->
                add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_SIGHT_VISITORS, strings.integer(count), find.visitorSource.orEmpty()))
            }
            find.countryRarity?.let { add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_COUNTRY_RARITY, strings.text(it.labelKey()))) }
            find.hubDistanceKm?.let { add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_HUB, strings.integer(it))) }
            find.elevationMeters?.let { add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_ALTITUDE, strings.integer(it.toLong()))) }
            if (find.roadlessIsland) add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_ROADLESS))
        }
    }
}
