package io.tripventory.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.annotation.RequiresApi
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.autovisit.AutoVisitConsent
import io.tripventory.compose.autovisit.autoVisitKeyedDigest
import io.tripventory.compose.autovisit.AutoVisitEngine
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.TravelModeAccess
import io.tripventory.compose.autovisit.TravelModeHost
import io.tripventory.compose.autovisit.TravelModePlatform
import io.tripventory.compose.autovisit.TravelModePolicy
import io.tripventory.compose.autovisit.TravelModeRegion
import io.tripventory.compose.autovisit.TravelModeStatus
import io.tripventory.compose.autovisit.TravelModeWakeups
import io.tripventory.compose.initializeDevelopmentApiBaseUrl
import io.tripventory.compose.explore.map.initAndroidOfflineMaps
import io.tripventory.compose.platform.initAndroidOfflineStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Travel Mode on Android: framework proximity alerts (at most 60 places and two re-arm regions) that only wake a
 * bounded burst. While it is on there is always a status notification with a "Turn off" action; without the
 * permissions for that, nothing is armed. The system may still limit it, which is shown and never worked around.
 */
internal object AndroidTravelMode : TravelModePlatform {
    const val EXTRA_BURST_ENDS_AT = "io.tripventory.extra.BURST_ENDS_AT"
    const val EXTRA_SLOT = "io.tripventory.extra.SLOT"
    const val EXTRA_ACCOUNT = "io.tripventory.extra.ACCOUNT"
    const val REARM_SLOT = TravelModePolicy.MAX_REGIONS
    private const val OUTER_REARM_SLOT = REARM_SLOT + 1
    const val BURST_NOTIFICATION_ID = 6420
    private const val STATUS_NOTIFICATION_ID = 6419
    private const val CHANNEL_ID = "tripventory_travel_mode"
    private const val REQUEST_WHEN_IN_USE = 6421
    private const val REQUEST_BACKGROUND = 6422
    private const val LOCATION_TIMEOUT_MS = 6_000L
    private const val REPLAN_TIMEOUT_MS = 8_000L
    private const val KEY_MONITORING = "monitoring"
    private const val KEY_WAKE_TOKEN = "wake-token"
    private const val KEY_BINDING = "wake-binding"
    private const val FRESH_LOCATION_MS = 5 * 60_000L
    private const val REARM_AFTER_MS = 30 * 60_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foreground: AndroidForegroundLocationSource? = null
    private var activity = WeakReference<Activity>(null)
    private var armJob: Job? = null
    private var armedFor: AutoVisitConsent? = null
    private var armedAtMs = 0L
    private var armedCount = 0

    /** Needed by every entry point, because a wakeup may start the process without the activity. */
    fun install(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        initAndroidOfflineStorage(app.filesDir)
        initAndroidOfflineMaps(app)
        initializeDevelopmentApiBaseUrl(BuildConfig.DEBUG_API_BASE_URL)
        foreground = AndroidForegroundLocationSource(app)
        AutoVisitRuntime.foregroundSource = foreground
        AutoVisitRuntime.travelMode = this
    }

    // --- Activity -----------------------------------------------------------------------------------------------

    fun onActivityStart(host: Activity) {
        activity = WeakReference(host)
        foreground?.setVisible(true)
        AutoVisitRuntime.hostStarted()
    }

    fun onActivityStop() {
        foreground?.setVisible(false)
        AutoVisitRuntime.foregroundStopped()
    }

    override fun requestPermissions() {
        scope.launch { requestNextPermission(afterWhenInUse = false) }
    }

    /** Background location is asked for on its own and only after precise location, as Android 11+ requires. */
    private fun requestNextPermission(afterWhenInUse: Boolean) {
        val host = activity.get() ?: return
        val missing = buildList {
            if (!app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= 33 && !app.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isNotEmpty() && !afterWhenInUse) {
            host.requestPermissions(missing.toTypedArray(), REQUEST_WHEN_IN_USE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && missing.isEmpty() &&
            !app.hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            host.requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQUEST_BACKGROUND)
        }
    }

    fun onPermissionsResult(requestCode: Int) {
        if (requestCode != REQUEST_WHEN_IN_USE && requestCode != REQUEST_BACKGROUND) return
        foreground?.setVisible(true)
        AutoVisitRuntime.hostStarted()
        if (requestCode == REQUEST_WHEN_IN_USE) requestNextPermission(afterWhenInUse = true)
    }

    // --- Monitoring ---------------------------------------------------------------------------------------------

    override fun apply(consent: AutoVisitConsent?) {
        scope.launch {
            armJob?.cancel()
            if (consent == null) disarm()
            else armJob = launch { AutoVisitRuntime.headless()?.let { arm(it, consent, force = false) } }
        }
    }

    /** Outlives the caller: the end of a burst must not cut the planning short and leave a wrong "paused". */
    fun startReplan(): Job = scope.launch { replan() }

    /** Runs from a wakeup and returns when monitoring has been re-planned. */
    suspend fun replan() {
        val engine = AutoVisitRuntime.headless() ?: return disarm()
        val hidden = engine.finishWithdrawals()
        if (hidden != null && hidden.travelModeActive(System.currentTimeMillis())) {
            // Another withdrawal could not be stored. Travel Mode was not switched off, so keep it and say what helps.
            return showStatus(hidden, TravelModeStatus.REOPEN_APP)
        }
        val consent = engine.snapshot.value.consent?.takeIf { it.travelModeActive(System.currentTimeMillis()) } ?: return disarm()
        val armedBefore = armedCount
        var finished = false
        try {
            withTimeoutOrNull(REPLAN_TIMEOUT_MS) {
                arm(engine, consent, force = true)
                finished = true
            }
        } finally {
            // Out of time, also when a slow start used up the receiver's own limit: the spent re-arm region cannot
            // fire again and a restart removed every alert, so say so instead of claiming to be on or showing nothing.
            // Another planning for the same consent may have succeeded meanwhile; then monitoring is really on.
            val armedMeanwhile = armedCount != armedBefore && armedFor == consent
            if (!finished && !armedMeanwhile && AutoVisitRuntime.stillWanted(engine, consent)) {
                armedFor = null
                showStatus(consent, TravelModeStatus.REOPEN_APP)
                scope.launch { engine.reportTravelMode(TravelModeStatus.REOPEN_APP) }
            }
        }
    }

    /** Registering an alert again fires it again when already inside, so opening the app repeatedly must not re-arm. */
    private suspend fun arm(engine: AutoVisitEngine, consent: AutoVisitConsent, force: Boolean) {
        if (!AutoVisitRuntime.stillWanted(engine, consent)) return
        if (!ensureWakeBinding(engine, consent)) { // The token could not be stored: nothing can be watched, so say so.
            report(engine, consent, TravelModeStatus.REOPEN_APP)
            return
        }
        setMonitoring(true)
        scheduleAlarms(consent) // Also while blocked: expiry and reminders apply to the visible status too.
        val blocked = blockedStatus()
        if (blocked != null) {
            removeAlerts()
            armedFor = null
            report(engine, consent, blocked)
            return
        }
        if (!force && armedFor == consent && System.currentTimeMillis() - armedAtMs in 0..REARM_AFTER_MS) {
            report(engine, consent, TravelModeStatus.ACTIVE)
            return
        }
        val catalogue = scope.launch { engine.warmUp() }
        val here = currentLocation()
        catalogue.join()
        val plan = here?.let { engine.planTravelMode(it.latitude, it.longitude) }
        // A switch-off or sign-out during the wait above must win over this older plan.
        if (!AutoVisitRuntime.stillWanted(engine, consent)) return
        if (plan == null) {
            armedFor = null
            // Alerts that are still registered stay useful, but the owner should know a refresh is needed.
            report(engine, consent, TravelModeStatus.REOPEN_APP)
            return
        }
        removeAlerts()
        val remainingMs = (consent.backgroundEndsAtMs ?: 0L) - System.currentTimeMillis()
        val armed = remainingMs > 0 && runCatching {
            plan.regions.take(TravelModePolicy.MAX_REGIONS).forEachIndexed { slot, region -> addAlert(slot, region, remainingMs) }
            plan.rearm?.let { addAlert(REARM_SLOT, it, remainingMs) }
            TravelModePolicy.outerRearm(plan.rearm, here.ageMillis())?.let { addAlert(OUTER_REARM_SLOT, it, remainingMs) }
        }.isSuccess
        if (armed) {
            armedFor = consent
            armedAtMs = System.currentTimeMillis()
        }
        report(engine, consent, if (armed) TravelModeStatus.ACTIVE else TravelModeStatus.REOPEN_APP)
        if (armed) armedCount++ // Counts only once its status was reported, so replan() can rely on it.
    }

    fun blockedStatus(): TravelModeStatus? {
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return TravelModePolicy.blockedBy(
            TravelModeAccess(
                preciseLocation = app.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION),
                backgroundLocation = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                    app.hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                statusVisible = statusVisible(),
                providerEnabled = manager.autoVisitProvider() != null,
            )
        )
    }

    /** The channel can be blocked on its own, which would hide the status and "Turn off". */
    private fun statusVisible(): Boolean {
        val notifications = app.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        createChannel()
        return notifications.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createChannel() {
        val name = AutoVisitRuntime.uiStrings().text(UiTextWorld.TRAVEL_MODE_CHANNEL)
        app.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_LOW))
    }

    private suspend fun report(engine: AutoVisitEngine, consent: AutoVisitConsent, status: TravelModeStatus) {
        engine.reportTravelMode(status)
        // Turned off or signed out while waiting: the notification must not come back.
        if (AutoVisitRuntime.stillWanted(engine, consent)) showStatus(consent, engine.shownStatus())
    }

    /** Only cleans up when something was set up, so people who never use Travel Mode pay nothing at each start. */
    fun disarm() {
        app.getSystemService(NotificationManager::class.java).cancel(STATUS_NOTIFICATION_ID)
        val old = wakeToken()
        // Invalidate before unregistering: callbacks already in Android's queue must fail closed.
        state().edit().remove(KEY_WAKE_TOKEN).remove(KEY_BINDING).commit()
        if (state().getBoolean(KEY_MONITORING, false) || old != null) {
            removeAlerts(old)
            val alarms = app.getSystemService(AlarmManager::class.java)
            for (action in listOf(TravelModeEventReceiver.ACTION_EXPIRED, TravelModeEventReceiver.ACTION_REMINDER)) {
                alarms.cancel(broadcast(action, 0, old))
            }
            runCatching { (app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(retryIntent(old, 0L)) }
        }
        TravelModeGeofenceService.finishRunning()
        setMonitoring(false)
    }

    private fun binding(engine: AutoVisitEngine, consent: AutoVisitConsent): String? {
        val raw = "${engine.accountNamespace}:${consent.epochId}:${consent.revision}:${consent.backgroundEndsAtMs}"
        return autoVisitKeyedDigest(raw)
    }

    private fun wakeToken() = state().getString(KEY_WAKE_TOKEN, null)
    private fun wakeUri(token: String?) = token?.let { Uri.parse("tripventory-travel://wake/$it") }
    fun wakeTokenOf(intent: Intent?): String? = intent?.data?.takeIf { it.scheme == "tripventory-travel" && it.host == "wake" }?.lastPathSegment

    /** The token is opaque and part of PendingIntent identity, never mutable matching extras. */
    fun acceptsWake(engine: AutoVisitEngine, token: String?): Boolean {
        val consent = engine.snapshot.value.consent ?: return false
        val expected = binding(engine, consent) ?: return false
        return token != null && token == wakeToken() && AutoVisitRuntime.isCurrent(engine) &&
            state().getString(KEY_BINDING, null) == expected
    }

    /** Still the registered token, although the stored consent has moved on: the process ended between the two. */
    fun isLeftover(token: String?): Boolean = token != null && token == wakeToken()

    /** The service could not enter the foreground although Android had accepted the start. */
    fun burstRefused(engine: AutoVisitEngine, token: String) {
        scope.launch { TravelModeWakeups(engine, wakeup(engine, token)).onStartRefused() }
    }

    /** One delivered wakeup, valid only as long as its [token] is. */
    fun wakeup(engine: AutoVisitEngine, token: String): TravelModeHost = object : TravelModeHost {
        override fun accepted() = acceptsWake(engine, token)
        override fun blockedStatus() = AndroidTravelMode.blockedStatus()
        override fun startBurst(endsAtMs: Long) = startBurst(endsAtMs, token)
        override fun requestStartRetry(endsAtMs: Long) = requestStartRetry(endsAtMs, token)
        override suspend fun replan() = AndroidTravelMode.replan()
        override fun showStatus(consent: AutoVisitConsent, status: TravelModeStatus, reminder: Boolean) =
            AndroidTravelMode.showStatus(consent, status, reminder)
    }

    private fun ensureWakeBinding(engine: AutoVisitEngine, consent: AutoVisitConsent): Boolean {
        val expected = binding(engine, consent) ?: return false
        if (state().getString(KEY_BINDING, null) == expected && wakeToken() != null) return true
        disarm()
        return state().edit().putString(KEY_BINDING, expected).putString(KEY_WAKE_TOKEN, UUID.randomUUID().toString()).commit()
    }

    private fun state() = app.getSharedPreferences("tripventory_travel_mode", Context.MODE_PRIVATE)

    private fun setMonitoring(on: Boolean) {
        if (state().getBoolean(KEY_MONITORING, false) != on) state().edit().putBoolean(KEY_MONITORING, on).apply()
    }

    @SuppressLint("MissingPermission") // blockedStatus() ran first; a later revocation throws and is reported.
    private fun addAlert(slot: Int, region: TravelModeRegion, expiresInMs: Long) {
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        manager.addProximityAlert(region.latitude, region.longitude, region.radiusM.toFloat(), expiresInMs, alertIntent(slot))
    }

    private fun removeAlerts(token: String? = wakeToken()) {
        armedFor = null
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (slot in 0..OUTER_REARM_SLOT) runCatching { manager.removeProximityAlert(alertIntent(slot, token)) }
    }

    /** Explicit target, so only this app receives it; mutable because the system adds the entering flag. */
    private fun alertIntent(slot: Int, token: String? = wakeToken()): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(app, TravelModeEventReceiver::class.java)
            .setAction(TravelModeEventReceiver.ACTION_REGION).setData(wakeUri(token)).putExtra(EXTRA_SLOT, slot)
        return PendingIntent.getBroadcast(app, slot, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    private fun broadcast(action: String, requestCode: Int, token: String? = wakeToken()): PendingIntent = PendingIntent.getBroadcast(
        app, requestCode, Intent(app, TravelModeEventReceiver::class.java).setAction(action).setData(wakeUri(token)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Names the account of the status, so a late tap cannot stop another one. Extras are readable by this app only. */
    private fun turnOffIntent(): PendingIntent = PendingIntent.getBroadcast(
        app, 0,
        Intent(app, TravelModeEventReceiver::class.java).setAction(TravelModeEventReceiver.ACTION_TURN_OFF).setData(wakeUri(wakeToken()))
            .putExtra(EXTRA_ACCOUNT, AutoVisitRuntime.headless()?.accountNamespace),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Inexact on purpose: consent is checked again on every wakeup, so an alarm never decides what is allowed. */
    private fun scheduleAlarms(consent: AutoVisitConsent) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val reminder = broadcast(TravelModeEventReceiver.ACTION_REMINDER, 0)
        val expiry = broadcast(TravelModeEventReceiver.ACTION_EXPIRED, 0)
        alarms.cancel(reminder)
        alarms.cancel(expiry)
        if (consent.untilOff) {
            val now = System.currentTimeMillis()
            val next = TravelModePolicy.nextReminderAt(consent.backgroundStartedAtMs ?: now, now)
            alarms.set(AlarmManager.RTC, next, reminder)
        } else {
            consent.backgroundEndsAtMs?.let { alarms.set(AlarmManager.RTC, it, expiry) }
        }
    }

    // --- Position for planning (memory only) --------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): Location? {
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val last = runCatching {
            manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }.minByOrNull { it.ageMillis() }
        }.getOrNull()
        if (last != null && last.ageMillis() <= FRESH_LOCATION_MS) return last
        val fallback = last?.takeIf { it.ageMillis() <= TravelModePolicy.MAX_PLANNING_AGE_MS }
        val provider = manager.autoVisitProvider() ?: return fallback
        val fresh = withTimeoutOrNull(LOCATION_TIMEOUT_MS) { awaitLocation(manager, provider) }
        return fresh?.takeIf { it.ageMillis() <= TravelModePolicy.MAX_PLANNING_AGE_MS } ?: fallback
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitLocation(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val signal = CancellationSignal()
                    continuation.invokeOnCancellation { signal.cancel() }
                    manager.getCurrentLocation(provider, signal, app.mainExecutor) { if (continuation.isActive) continuation.resume(it) }
                } else {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resume(location)
                        }
                        override fun onProviderEnabled(provider: String) = Unit
                        override fun onProviderDisabled(provider: String) = Unit
                        @Deprecated("Deprecated by Android")
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    }
                    continuation.invokeOnCancellation { manager.removeUpdates(listener) }
                    manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                }
            } catch (_: SecurityException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    // --- Notifications ------------------------------------------------------------------------------------------

    fun showStatus(consent: AutoVisitConsent, status: TravelModeStatus, reminder: Boolean = false) {
        val strings = AutoVisitRuntime.uiStrings()
        val active = status == TravelModeStatus.ACTIVE
        val title = strings.text(if (active) UiTextWorld.TRAVEL_MODE_TITLE else UiTextWorld.TRAVEL_MODE_PAUSED_TITLE)
        val text = when {
            status == TravelModeStatus.BACKGROUND_START_DENIED -> strings.text(UiTextWorld.TRAVEL_MODE_START_DENIED_TEXT)
            !active -> strings.text(UiTextWorld.TRAVEL_MODE_PAUSED_TEXT)
            reminder -> strings.text(UiTextWorld.TRAVEL_MODE_REMINDER_TEXT)
            consent.untilOff -> strings.text(UiTextWorld.TRAVEL_MODE_ACTIVE_UNTIL_OFF)
            else -> strings.text(
                UiTextWorld.TRAVEL_MODE_ACTIVE_UNTIL,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, java.util.Locale.forLanguageTag(strings.language.tag))
                    .format(Date(consent.backgroundEndsAtMs ?: 0L)),
            )
        }
        val turnOff = Notification.Action.Builder(
            null, strings.text(UiTextWorld.TRAVEL_MODE_TURN_OFF), turnOffIntent(),
        ).build()
        val notification = builder(title, text).setOngoing(true).setOnlyAlertOnce(!reminder).addAction(turnOff)
            .setDeleteIntent(broadcast(TravelModeEventReceiver.ACTION_STATUS_DISMISSED, 0)).build()
        app.getSystemService(NotificationManager::class.java).notify(STATUS_NOTIFICATION_ID, notification)
    }

    fun burstNotification(): Notification {
        val strings = AutoVisitRuntime.uiStrings()
        return builder(strings.text(UiTextWorld.TRAVEL_MODE_BURST_TITLE), strings.text(UiTextWorld.TRAVEL_MODE_BURST_TEXT))
            .setOngoing(true).build()
    }

    private fun builder(title: String, text: String): Notification.Builder {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createChannel()
            Notification.Builder(app, CHANNEL_ID)
        } else @Suppress("DEPRECATION") Notification.Builder(app)
        val open = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return builder.setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
    }

    // --- Burst start --------------------------------------------------------------------------------------------

    /** Returns false when Android refuses a foreground service from the background. */
    fun startBurst(endsAtMs: Long, token: String): Boolean = try {
        val intent = Intent(app, TravelModeGeofenceService::class.java).setData(wakeUri(token)).putExtra(EXTRA_BURST_ENDS_AT, endsAtMs)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent) else app.startService(intent)
        true
    } catch (_: IllegalStateException) { // ForegroundServiceStartNotAllowedException on Android 12+
        false
    } catch (_: SecurityException) {
        false
    }

    /** One ordinary single location delivery, after which Android may allow the start; never repeated. */
    @SuppressLint("MissingPermission")
    fun requestStartRetry(endsAtMs: Long, token: String): Boolean {
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val provider = manager.autoVisitProvider() ?: return false
        val pending = retryIntent(token, endsAtMs)
        return runCatching {
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, pending)
        }.isSuccess
    }

    private fun retryIntent(token: String?, endsAtMs: Long): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(app, TravelModeEventReceiver::class.java)
            .setAction(TravelModeEventReceiver.ACTION_RETRY).setData(wakeUri(token)).putExtra(EXTRA_BURST_ENDS_AT, endsAtMs)
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT or mutable)
    }
}
