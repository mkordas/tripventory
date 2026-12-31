package io.tripventory.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.tripventory.compose.FlightPulseDevice
import java.util.UUID

internal fun installFlightAlerts(activity: MainActivity) {
    fun register(granted: Boolean) {
        if (!granted) return FlightPulseDevice.complete("", "ANDROID", "")
        val prefs = activity.getSharedPreferences("pulse", Context.MODE_PRIVATE)
        val id = prefs.getString("device", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device", it).apply()
        }
        FirebaseMessaging.getInstance().token.addOnCompleteListener {
            FlightPulseDevice.complete(id, "ANDROID", if (it.isSuccessful) it.result else "")
        }
    }
    val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { register(it) }
    FlightPulseDevice.install {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else register(activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
    }
}

class FlightAlertService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val id = data["flight"]?.takeIf { it.matches(Regex("[a-f0-9-]{36}")) } ?: return
        val ttl = (data["expires"]?.toLongOrNull() ?: return) - System.currentTimeMillis()
        if (ttl !in 1L..300000L) return
        val revision = data["event"]?.toLongOrNull() ?: return
        val prefs = getSharedPreferences("pulse", MODE_PRIVATE)
        if (prefs.getString("device", null) != data["device"] || prefs.getLong(id, 0) >= revision) return
        if (data["end"] == "true") cancelPulseReminders(this,id)
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val channel = if (data["urgent"] == "true") "pulse-important" else "pulse"
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channel, "Flight Pulse" + if (channel == "pulse") "" else " !",
                if (channel == "pulse") NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH))
            Notification.Builder(this, channel).setTimeoutAfter(ttl)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val intent = Intent(this, MainActivity::class.java).setAction("pulse.$id").putExtra("pulse", id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val click = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val card = builder.setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Tripventory").setContentText(data["body"]).setContentIntent(click)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        try {
            manager.notify(id, 1, card)
            prefs.edit().putLong(id, revision).apply()
        } catch (_: SecurityException) { /* Permission changed during delivery. */ }
    }
}
