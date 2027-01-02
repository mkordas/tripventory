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

/** Overlay state lives outside the flights LazyColumn so the dialog can close without disposing its host. */
internal object ConfirmedChangeRevealSession {
    var change by mutableStateOf<ConfirmedChangeDto?>(null)
        private set
    var visible by mutableStateOf(false)
        private set
    var accountNamespace by mutableStateOf("local")
        private set
    var api: TravelDataApi? = null
        private set
    var readCache: OfflineReadCache? = null
        private set
    var navigation: DiscoveryNavigation? = null
        private set

    fun show(
        accountNamespace: String,
        change: ConfirmedChangeDto,
        api: TravelDataApi,
        readCache: OfflineReadCache,
        navigation: DiscoveryNavigation?,
    ) {
        this.accountNamespace = accountNamespace
        this.change = change
        this.api = api
        this.readCache = readCache
        this.navigation = navigation
        visible = true
    }

    fun dismiss() {
        visible = false
    }

    fun clear() {
        visible = false
        change = null
        api = null
        readCache = null
        navigation = null
    }
}

@Composable
internal fun ConfirmedChangeRevealOverlay() {
    val change = ConfirmedChangeRevealSession.change
    val api = ConfirmedChangeRevealSession.api
    val readCache = ConfirmedChangeRevealSession.readCache
    if (api == null || readCache == null) return
    ConfirmedChangeRevealHost(
        change = change,
        visible = ConfirmedChangeRevealSession.visible,
        api = api,
        readCache = readCache,
        accountNamespace = ConfirmedChangeRevealSession.accountNamespace,
        discoveryNavigation = ConfirmedChangeRevealSession.navigation,
        onDismiss = { ConfirmedChangeRevealSession.dismiss() },
        onPending = { ConfirmedChangeRevealSession.dismiss() },
    )
}

@Composable
internal fun ConfirmedChangeRevealHost(
    change: ConfirmedChangeDto?,
    visible: Boolean,
    api: TravelDataApi,
    readCache: OfflineReadCache,
    accountNamespace: String,
    discoveryNavigation: DiscoveryNavigation?,
    onDismiss: () -> Unit,
    onPending: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    if (!visible || change == null) return
    fun leaveThen(block: () -> Unit) {
        onDismiss()
        scope.launch {
            withFrameNanos { }
            block()
        }
    }
    WorldRevealModal(
        change = change,
        api = api,
        readCache = readCache,
        onDismiss = onDismiss,
        onNext = { action ->
            when (action) {
                ConfirmedChangeNextAction.PENDING -> {
                    onDismiss()
                    onPending()
                }
                ConfirmedChangeNextAction.DISCOVERIES -> {
                    rememberReviewSession(accountNamespace, change)
                    leaveThen { discoveryNavigation?.openAchievements?.invoke() }
                }
                ConfirmedChangeNextAction.ATLAS -> {
                    leaveThen { discoveryNavigation?.openAtlas?.invoke() }
                }
            }
        },
        onWhy = { discovery ->
            when (discovery.kind) {
                DiscoveryKind.FIRST_ITEM, DiscoveryKind.TROPHY_TIER -> {
                    rememberReviewSession(accountNamespace, change)
                    val familyId = if (discovery.kind == DiscoveryKind.FIRST_ITEM) {
                        io.tripventory.shared.domain.reveal.ConfirmedChangeDiff.FIRST_STAMP_REF_ID
                    } else {
                        discovery.refId
                    }
                    BatchReviewSession.requestFamily(accountNamespace, familyId)
                    leaveThen { discoveryNavigation?.openAchievements?.invoke() }
                }
                DiscoveryKind.SET_COMPLETED -> {
                    leaveThen { discoveryNavigation?.openCollections?.invoke() }
                }
                DiscoveryKind.NEW_ENTITY -> {
                    leaveThen { discoveryNavigation?.openEntity?.invoke(discovery.refId) }
                }
            }
        },
    )
}

internal fun rememberReviewSession(accountNamespace: String, change: ConfirmedChangeDto) {
    val keys = ConfirmedChangeRevealLogic.sessionKeys(change)
    BatchReviewSession.remember(
        accountNamespace = accountNamespace,
        keys = keys,
        totalDiscoveries = change.totalDiscoveries,
        overflow = ConfirmedChangeRevealLogic.overflow(change),
    )
}

internal fun presentConfirmedChange(
    accountNamespace: String,
    change: ConfirmedChangeDto,
    api: TravelDataApi,
    readCache: OfflineReadCache,
    navigation: DiscoveryNavigation?,
): Boolean {
    if (!ConfirmedChangeRevealLogic.shouldPresent(change)) return false
    rememberReviewSession(accountNamespace, change)
    ConfirmedChangeRevealSession.show(accountNamespace, change, api, readCache, navigation)
    return true
}
