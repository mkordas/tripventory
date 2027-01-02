package io.tripventory.compose.imports

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import io.tripventory.compose.DiscoveryNavigation
import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** One rendered account/generation. A revoked generation cannot publish or navigate. */
internal class ConfirmedChangeRevealSession(
    private val accountNamespace: String,
    private val isCurrent: () -> Boolean,
    private val pinApi: (TravelDataApi) -> TravelDataApi?,
    private val ownerCache: OfflineReadCache? = null,
) {
    internal data class Payload(
        val serial: Long,
        val change: ConfirmedChangeDto,
        val api: TravelDataApi,
        val navigation: DiscoveryNavigation?,
    )

    private var retired = false
    private var cabinetEpoch = 0L
    private var cabinetDenied by mutableStateOf(ownerCache?.privateReadDenied(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS) == true)
    private var serial = 0L
    private var payload by mutableStateOf<Payload?>(null)
    val batch = BatchReviewSession(accountNamespace, ::reviewCurrent)
    /** Only actual login replacement/disposal permanently retires this instance. */
    fun current(): Boolean = !retired && isCurrent()
    fun cabinetReadEpoch(): Long? = cabinetEpoch.takeIf { current() }
    fun cabinetReadCurrent(epoch: Long): Boolean = current() && epoch == cabinetEpoch
    fun reviewCurrent(): Boolean = current() && !cabinetDenied &&
        ownerCache?.privateReadDenied(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS) != true
    fun reviewCurrent(epoch: Long): Boolean = cabinetReadCurrent(epoch) && reviewCurrent()
    fun account(): String = accountNamespace
    fun payload(): Payload? = payload.takeIf { reviewCurrent() }
    fun scopedApi(api: TravelDataApi): TravelDataApi? = if (current()) pinApi(api) else null

    fun show(accountNamespace: String, change: ConfirmedChangeDto, api: TravelDataApi,
             readCache: OfflineReadCache, navigation: DiscoveryNavigation?): Boolean {
        if (accountNamespace != this.accountNamespace || !reviewCurrent() ||
            !ConfirmedChangeRevealLogic.shouldPresent(change)) return false
        val scoped = scopedApi(api) ?: return false
        if (!reviewCurrent()) return false
        serial++
        rememberReviewSession(batch, accountNamespace, change)
        batch.suppress(accountNamespace, ConfirmedChangeRevealLogic.trophyUnlockKeys(change))
        coordinateSeenUnlocks(ownerCache ?: readCache, change)
        payload = Payload(serial, change, scoped, navigation)
        return true
    }

    /** Release private DTOs, API and callbacks immediately, even if the route remains mounted. */
    fun dismiss(): Long {
        payload = null
        return ++serial
    }

    /** Callback ownership is both the current login and the exact displayed payload. */
    fun accepts(expected: Payload): Boolean = reviewCurrent() && payload === expected && serial == expected.serial

    fun dismiss(expected: Payload): Long? = if (accepts(expected)) dismiss() else null

    /** A verified denial of this review/cabinet's own scope invalidates all earlier cabinet
     * attempts before any suspension. The old modal may never revoke a replacement payload. */
    suspend fun denyCabinet(expected: Payload? = null, fallbackCache: OfflineReadCache? = null,
                            expectedEpoch: Long? = null): Boolean {
        if (!current() || (expected != null && !accepts(expected)) ||
            (expectedEpoch != null && !cabinetReadCurrent(expectedEpoch))) return false
        val cache = ownerCache ?: fallbackCache ?: return false
        val key = OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS
        val denialAttempt = cache.beginPrivateRead(key)
        // Invalidate prior review callbacks and held cabinet receipts now, but leave the
        // exact live login available for an explicit, freshly pinned Retry.
        cabinetEpoch++
        cabinetDenied = true
        dismiss()
        batch.clear()
        withContext(NonCancellable) {
            cache.resolvePrivateRead(key, denialAttempt, false, listOf(key))
        }
        return true
    }

    /** The denial can be lifted only by this epoch's actual authenticated cabinet
     * response and the existing exact private-cache grant receipt. */
    suspend fun grantCabinetRead(epoch: Long, cache: OfflineReadCache, attempt: Long,
                                 fresh: io.tripventory.shared.api.AchievementsDto,
                                 stillCurrent: () -> Boolean = { true }): Boolean {
        fun valid() = cabinetReadCurrent(epoch) && stillCurrent()
        if (!valid() || (ownerCache != null && ownerCache !== cache)) return false
        val key = OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS
        val recovering = cabinetDenied || cache.privateReadDenied(key)
        if (!cache.grantWrappedAchievements(attempt, fresh, ::valid)) return false
        if (!valid() || !cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key)) return false
        // Even if the cache's denial marker became unavailable, a denied review
        // must not reopen on an optimistic local write. Require the exact receipt.
        if (recovering && (io.tripventory.compose.cancellableRunCatching {
                kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                    cache.confirmsPersisted(key, io.tripventory.shared.api.AchievementsDto.serializer(), fresh)
                }
            }.getOrNull() != true || !valid() || !cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key))) return false
        cabinetDenied = false
        return true
    }

    fun navigationCurrent(receipt: Long): Boolean = reviewCurrent() && receipt == serial

    fun retire() {
        retired = true
        cabinetEpoch++
        cabinetDenied = true
        dismiss()
        batch.clear()
    }
}

internal val LocalConfirmedChangeRevealSession =
    androidx.compose.runtime.staticCompositionLocalOf<ConfirmedChangeRevealSession?> { null }

@Composable
internal fun ConfirmedChangeRevealOverlay() {
    val session = LocalConfirmedChangeRevealSession.current ?: return
    // This scope outlives the dialog, not the authenticated session.
    val scope = rememberCoroutineScope()
    val payload = session.payload() ?: return
    // Keep the overlay scope alive across dismissal, but key all modal effects and
    // coroutine scopes by the immutable payload serial so replacement cancels old Why reads.
    androidx.compose.runtime.key(session, payload.serial) {
        ConfirmedChangeRevealHost(
            change = payload.change,
            visible = true,
            api = payload.api,
            accountNamespace = session.account(),
            batch = session.batch,
            discoveryNavigation = payload.navigation,
            isCurrentPayload = { session.accepts(payload) },
            onDismiss = { session.dismiss(payload) },
            onPending = { session.dismiss(payload) },
            onDenied = { session.denyCabinet(payload) },
            onLeave = leave@{ block ->
                val receipt = session.dismiss(payload) ?: return@leave
                scope.launch {
                    withFrameNanos { }
                    if (session.navigationCurrent(receipt)) block()
                }
            },
        )
    }
}

@Composable
internal fun ConfirmedChangeRevealHost(
    change: ConfirmedChangeDto?,
    visible: Boolean,
    api: TravelDataApi,
    accountNamespace: String,
    batch: BatchReviewSession,
    discoveryNavigation: DiscoveryNavigation?,
    isCurrentPayload: () -> Boolean,
    onDismiss: () -> Unit,
    onPending: () -> Unit,
    onDenied: suspend () -> Unit,
    onLeave: (() -> Unit) -> Unit,
) {
    if (!visible || change == null) return
    WorldRevealModal(
        change = change,
        api = api,
        onDismiss = onDismiss,
        onDenied = onDenied,
        onNext = next@{ action ->
            if (!isCurrentPayload()) return@next
            when (action) {
                ConfirmedChangeNextAction.PENDING -> onPending()
                ConfirmedChangeNextAction.DISCOVERIES -> {
                    rememberReviewSession(batch, accountNamespace, change)
                    onLeave { discoveryNavigation?.openAchievements?.invoke() }
                }
                ConfirmedChangeNextAction.ATLAS -> {
                    onLeave { discoveryNavigation?.openAtlas?.invoke() }
                }
            }
        },
        onWhy = why@{ discovery ->
            if (!isCurrentPayload()) return@why
            when (discovery.kind) {
                DiscoveryKind.TROPHY_TIER -> {
                    rememberReviewSession(batch, accountNamespace, change)
                    batch.requestFamily(accountNamespace, discovery.refId)
                    onLeave { discoveryNavigation?.openAchievements?.invoke() }
                }
                DiscoveryKind.FIRST_ITEM, DiscoveryKind.SET_COMPLETED -> Unit // explained in place after fresh proof
                DiscoveryKind.NEW_ENTITY -> {
                    onLeave { discoveryNavigation?.openEntity?.invoke(discovery.refId) }
                }
            }
        },
    )
}

internal fun rememberReviewSession(batch: BatchReviewSession, accountNamespace: String, change: ConfirmedChangeDto) {
    val keys = ConfirmedChangeRevealLogic.sessionKeys(change)
    batch.remember(
        accountNamespace = accountNamespace,
        keys = keys,
        totalDiscoveries = change.totalDiscoveries,
        overflow = ConfirmedChangeRevealLogic.overflow(change),
    )
}
