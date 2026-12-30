package io.tripventory.compose.autovisit

import com.russhwolf.settings.Settings
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platformLanguageTag
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.time.Clock

/**
 * The single engine of this process, shared by the open app and by Travel Mode wakeups that run without any UI.
 * Confined to the main thread.
 */
object AutoVisitRuntime {
    /** Installed by the platform host before the engine is used; absent on platforms without support. */
    var foregroundSource: LocationSource? = null
    var travelMode: TravelModePlatform? = null

    private const val ACTIVE_ACCOUNT_KEY = "tripventory.autovisit.active-account"
    /** Replaced only by tests. */
    internal var settingsOverride: Settings? = null
    internal var storageOverride: OfflineCacheStorage? = null
    private val defaultSettings by lazy { Settings() }
    private val settings get() = settingsOverride ?: defaultSettings
    private var current: AutoVisitEngine? = null
    // A failed persistent sign-out must not resurrect the account in this process.
    internal var headlessBlocked = false

    /** The engine of the signed-in account. Switching accounts first stops everything of the previous one. */
    fun bind(
        accountNamespace: String,
        places: PlaceOfflineCatalogue,
        readCache: OfflineReadCache,
        outbox: OfflineOutbox,
    ): AutoVisitEngine {
        current?.let { if (it.accountNamespace == accountNamespace) return it else it.release() }
        settings.putString(ACTIVE_ACCOUNT_KEY, accountNamespace)
        headlessBlocked = false
        return create(accountNamespace, places, readCache, outbox)
    }

    /** For a wakeup without UI: the account that was signed in last, or null after sign-out. */
    fun headless(): AutoVisitEngine? {
        current?.let { return it }
        if (headlessBlocked) return null
        val account = settings.getStringOrNull(ACTIVE_ACCOUNT_KEY) ?: return null
        // The same platform store the app writes to. Settings alone would hide the account's visited places.
        val storage = storageOverride ?: OfflineStorageProvider.cacheStorage(SettingsCacheStorage(settings))
        val store = PlaceLocalStore(storage)
        // Detection never needs the network: a wakeup only reads the verified local edition.
        val places = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("Travel Mode reads local copies only") }, store))
        return create(
            account,
            places,
            OfflineReadCache(storage, account),
            OfflineOutbox(settings, account, autoVisitCipher = AutoVisitCryptoBridge.cipher()),
        )
    }

    /** False once the account signed out or changed; work that was waiting must then leave no trace. */
    fun isCurrent(engine: AutoVisitEngine): Boolean = current === engine

    /** False after a switch-off, a changed consent, a sign-out or an account switch: late work must show nothing. */
    fun stillWanted(engine: AutoVisitEngine, consent: AutoVisitConsent): Boolean =
        isCurrent(engine) && engine.snapshot.value.consent == consent

    /** Notification texts in the language chosen in the app, also without any UI. */
    fun uiStrings(): UiStrings =
        UiStrings(UiLanguages.fromCode(settings.getStringOrNull("tripventory.ui.language") ?: UiLanguages.SYSTEM, platformLanguageTag()))

    /** Back in front: refreshes monitoring, for example after a force-stop or a permission change. */
    fun hostStarted() {
        current?.requestResume()
    }

    /** Invalidate an active foreground capture even when Compose stays mounted behind the activity. */
    fun foregroundStopped() {
        current?.closeSession(AutoVisitTrigger.FOREGROUND)
    }

    /**
     * "Turn off" in the status notification, which names the account it was shown for; unknown means the current one.
     * False when it belonged to another account: that one is stopped before its next sign-in, the current one goes on.
     */
    suspend fun turnOffFromStatus(statusAccount: String?): Boolean {
        val engine = headless()
        if (statusAccount != null && statusAccount != engine?.accountNamespace) {
            val store = AutoVisitStore(settings, statusAccount)
            if (store.hasState()) store.request(WithdrawalKind.TRAVEL_MODE, Clock.System.now().toEpochMilliseconds())
            return false
        }
        engine?.stopTravelMode()
        return engine != null
    }

    /** Account erasure on this device, before the queue and caches are cleared. Works without a bound engine too. */
    suspend fun erase(account: String) {
        try {
            current?.takeIf { it.accountNamespace == account }?.erase()
        } finally {
            signedOut()
        }
        AutoVisitStore(settings, account).clear()
    }

    fun signedOut() {
        headlessBlocked = true
        val previous = current
        current = null
        previous?.release() ?: travelMode?.apply(null)
        settings.remove(ACTIVE_ACCOUNT_KEY)
        io.tripventory.compose.autopilot.AutopilotUiState.resetForSignOut()
    }

    private fun create(
        account: String, places: PlaceOfflineCatalogue, readCache: OfflineReadCache, outbox: OfflineOutbox,
    ) = AutoVisitEngine(
        accountNamespace = account,
        settings = settings,
        outbox = outbox,
        context = OfflineAutoVisitContextSource(places, readCache, outbox),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        travelMode = { travelMode },
    ).also { current = it }
}
