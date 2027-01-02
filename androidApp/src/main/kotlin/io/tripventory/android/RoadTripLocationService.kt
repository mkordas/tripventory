package io.tripventory.android

import io.tripventory.compose.UiTextWorld
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** Foreground location service keeps an explicitly started trip recording while the app is backgrounded. */
class RoadTripLocationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var locationManager: LocationManager? = null
    private var listener: LocationListener? = null

    override fun onCreate() {
        super.onCreate()
    }

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        val languageTag = intent?.getStringExtra(EXTRA_LANGUAGE_TAG) ?: Locale.getDefault().toLanguageTag()
        val strings = UiStrings(UiLanguages.fromTag(languageTag))
        createNotificationChannel(strings)
        val notification = buildNotification(strings)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (listener == null) startGps()
        return START_NOT_STICKY
    }

    private fun startGps() {
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = manager
        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val sample = DeviceLocationSample(
                    clientSampleId = UUID.randomUUID().toString(),
                    recordedAt = utcTimestamp(location.time),
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracyMeters = location.accuracy.toDouble().coerceAtLeast(0.0),
                    altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                    speedMetersPerSecond = if (location.hasSpeed()) location.speed.toDouble().coerceAtLeast(0.0) else null,
                    headingDegrees = if (location.hasBearing()) location.bearing.toDouble().mod(360.0).coerceAtLeast(0.0) else null,
                    ageMillis = location.ageMillis(),
                    isMock = location.isSimulated()
                )
                scope.launch { AndroidLocationBus.samples.emit(sample) }
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) {
                scope.launch { AndroidLocationBus.errors.emit(DeviceLocationError.GPS_DISABLED) }
            }
            @Deprecated("Deprecated by Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        listener = locationListener
        try {
            // Do not emit last-known cached locations: they can predate the recording session.
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5_000L, 10f, locationListener, Looper.getMainLooper())
        } catch (_: SecurityException) {
            scope.launch { AndroidLocationBus.errors.emit(DeviceLocationError.LOCATION_PERMISSION_REVOKED) }
            stopSelf()
        } catch (error: Exception) {
            scope.launch { AndroidLocationBus.errors.emit(DeviceLocationError.GPS_PROVIDER_UNAVAILABLE) }
            stopSelf()
        }
    }

    override fun onDestroy() {
        io.tripventory.compose.autopilot.LiveActivityBridge.listener = null
        listener?.let { runCatching { locationManager?.removeUpdates(it) } }
        listener = null
        locationManager = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: android.content.Intent?): IBinder? = null

    private fun createNotificationChannel(strings: UiStrings) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                strings.text(UiTextWorld.GPS_NOTIFICATION_CHANNEL),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(strings: UiStrings): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        val notification = builder
            .setContentTitle(strings.text(UiTextWorld.GPS_NOTIFICATION_TITLE))
            .setContentText(strings.text(UiTextWorld.GPS_NOTIFICATION_TEXT))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        io.tripventory.compose.autopilot.LiveActivityBridge.listener = { snap ->
            if (snap != null) {
                val nm = getSystemService(NotificationManager::class.java)
                val ui = io.tripventory.compose.autovisit.AutoVisitRuntime.uiStrings()
                val pausedLabel = ui.text(io.tripventory.compose.UiTextAutopilot.STATUS_PAUSED)
                val placesLabel = ui.text(io.tripventory.compose.UiTextAutopilot.DISCOVERIES_TITLE)
                val body = if (snap.lockScreenPrivate) {
                    "${snap.distanceKm} km · ${snap.discoveryCount} $placesLabel"
                } else {
                    val last = snap.lastPlaceName?.let { " · $it" }.orEmpty()
                    "${snap.distanceKm} km · ${snap.discoveryCount} $placesLabel$last"
                }
                val title = if (snap.paused) "${snap.title} ($pausedLabel)" else snap.title
                val updated = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
                else @Suppress("DEPRECATION") Notification.Builder(this))
                    .setContentTitle(title)
                    .setContentText(body)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .build()
                nm?.notify(NOTIFICATION_ID, updated)
            }
        }
        return notification
    }

    private fun utcTimestamp(epochMillis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(epochMillis))

    companion object {
        const val EXTRA_LANGUAGE_TAG = "io.tripventory.extra.LANGUAGE_TAG"
        private const val CHANNEL_ID = "tripventory_road_trip_recording"
        private const val NOTIFICATION_ID = 6418
    }
}
