package io.tripventory.android

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import io.tripventory.compose.NativePulsePlans
import io.tripventory.compose.FlightPulseDevice
import org.json.JSONArray

internal fun installPulseReminders(activity: MainActivity) {
    fun open(intent: Intent) {
        intent.getStringExtra("pulse")?.let(FlightPulseDevice::open)
        intent.removeExtra("pulse")
    }
    open(activity.intent)
    activity.addOnNewIntentListener { open(it) }
    val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { NativePulsePlans.complete(it) }
    val app = activity.applicationContext
    NativePulsePlans.install({ json -> schedulePulse(app, json) }, {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else NativePulsePlans.complete(activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
    })
}

private fun alarm(context: Context, key: String, intent: Intent) = PendingIntent.getBroadcast(
    context, 0, intent.setAction("pulse.$key"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

private fun schedulePulse(context: Context, json: String) {
    val manager = context.getSystemService(AlarmManager::class.java)
    val storage = context.getSharedPreferences("pulse-local", Context.MODE_PRIVATE)
    val old = storage.getStringSet("alarms", emptySet()).orEmpty()
    val keys = mutableSetOf<String>()
    val plans = JSONArray(json)
    for (i in 0 until plans.length()) {
        val plan = plans.getJSONObject(i)
        val hours = plan.getJSONArray("reminders")
        for (j in 0 until hours.length()) {
            val id = plan.getString("id")
            val h = hours.getInt(j)
            val at = plan.getLong("departure") - h * 3600000L
            if (at <= System.currentTimeMillis() || keys.size >= 48) continue
            val key = "$id.$h"
            keys += key
            val intent = Intent(context, PulseReminder::class.java).putExtra("flight", id).putExtra("time", at)
                .putExtra("title", plan.getString("title")).putExtra("key",key)
            manager.setWindow(AlarmManager.RTC_WAKEUP, at, 600000L, alarm(context, key, intent))
        }
    }
    (old - keys).forEach { manager.cancel(alarm(context, it, Intent(context, PulseReminder::class.java))) }
    storage.edit().putStringSet("alarms", keys).apply()
    if (plans.length() == 0) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.activeNotifications.filter { it.id in 1..2 && it.tag?.matches(Regex("[a-f0-9-]{36}")) == true }
            .forEach { notifications.cancel(it.tag,it.id) }
    }
}

internal fun cancelPulseReminders(context: Context, flight: String) {
    val storage = context.getSharedPreferences("pulse-local", Context.MODE_PRIVATE)
    val keys = storage.getStringSet("alarms", emptySet()).orEmpty()
    val matching = keys.filter { it.startsWith("$flight.") }
    val manager = context.getSystemService(AlarmManager::class.java)
    matching.forEach { manager.cancel(alarm(context, it, Intent(context, PulseReminder::class.java))) }
    storage.edit().putStringSet("alarms", keys - matching.toSet()).apply()
    context.getSystemService(NotificationManager::class.java).cancel(flight, 2)
}

class PulseReminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("flight") ?: return
        val key = intent.getStringExtra("key") ?: return
        val storage = context.getSharedPreferences("pulse-local", Context.MODE_PRIVATE)
        if (key !in storage.getStringSet("alarms", emptySet()).orEmpty()) return
        if (System.currentTimeMillis() - intent.getLongExtra("time",0) !in 0L..900000L) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val channel = "pulse-reminder"
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channel,"Flight Pulse",NotificationManager.IMPORTANCE_DEFAULT))
            Notification.Builder(context,channel).setTimeoutAfter(900000L)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val click = Intent(context, MainActivity::class.java).setAction("pulse.$id").putExtra("pulse",id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val card = builder.setSmallIcon(R.mipmap.ic_launcher).setContentTitle(intent.getStringExtra("title"))
            .setContentText("Flight Pulse · T−" + key.substringAfterLast('.') + " h")
            .setContentIntent(PendingIntent.getActivity(context, 0, click, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try {
            manager.notify(id,2,card)
        } catch (_: SecurityException) { /* revoked by OS */ }
    }
}
