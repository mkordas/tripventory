package io.tripventory.compose.motion.export

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import androidx.compose.runtime.*
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.*
import java.io.File

/** Only synthetic preview files live here. The activity can be recreated while encoding. */
internal object PreviewRender {
    var status by mutableStateOf("Sprawdzam dostępne formaty…")
    var report by mutableStateOf("")
    var frameCount by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var result by mutableStateOf<File?>(null)
    fun destination(ctx: Context) = File(ctx.filesDir, "Wrapped.mp4")

    fun launch(ctx: Context, profile: MotionOutputProfile) {
        if (busy) return
        busy = true
        frameCount = 0
        status = "Przygotowuję film…"
        report = ""
        try {
            ctx.startForegroundService(Intent(ctx, Mp4RenderService::class.java).putExtra("profile", profile.id))
        } catch (_: RuntimeException) {
            busy = false
            status = "Android nie pozwolił uruchomić eksportu. Spróbuj ponownie."
        }
    }

    fun cancel(ctx: Context) {
        ctx.startService(Intent(ctx, Mp4RenderService::class.java).setAction("cancel"))
    }
}

class Mp4RenderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var task: Job? = null
    private val notifications by lazy { getSystemService(NotificationManager::class.java)!! }
    private val channel = "mp4_render"
    private val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    override fun onBind(intent: Intent?) = null

    private fun notification(finished: Boolean = false): Notification {
        val open = PendingIntent.getActivity(this, 1, Intent(this, Mp4PreviewActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val builder = Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Tripventory MP4")
            .setContentText(PreviewRender.status)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(!finished).setAutoCancel(finished)
        if (!finished) {
            val stop = PendingIntent.getService(this, 2, Intent(this, Mp4RenderService::class.java).setAction("cancel"), flags)
            builder.setProgress(600, PreviewRender.frameCount, false)
                .addAction(Notification.Action.Builder(null, "Anuluj", stop).build())
        }
        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") {
            if (task == null) stopSelf() else task?.cancel()
            return START_NOT_STICKY
        }
        if (task != null) return START_NOT_STICKY
        notifications.createNotificationChannel(NotificationChannel(channel, "Eksport filmu", NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        try {
            startForeground(41, notification(), type)
        } catch (_: RuntimeException) {
            PreviewRender.status = "Android odmówił uruchomienia usługi eksportu."
            PreviewRender.busy = false
            stopSelf()
            return START_NOT_STICKY
        }
        notifications.cancel(42)
        task = scope.launch {
            val wake = getSystemService(PowerManager::class.java)!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tripventory:MP4")
            try {
                wake.acquire(60 * 60_000L)
                val p = MotionOutputProfile.allNative.single { it.id == intent?.getStringExtra("profile") }
                render(p)
            } catch (_: CancellationException) {
                PreviewRender.status = "Anulowano eksport."
            } catch (e: Exception) {
                PreviewRender.status = "Eksport nie powiódł się. Możesz powtórzyć test."
                PreviewRender.report += "\n${e.javaClass.simpleName}"
            } finally {
                if (wake.isHeld) wake.release()
                PreviewRender.busy = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (notifications.areNotificationsEnabled()) notifications.notify(42, notification(true))
                task = null
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun render(profile: MotionOutputProfile) = with(PreviewRender) {
        val profiles = withContext(Dispatchers.IO) { androidMotionCodecs() }
        report = profiles.getValue(profile)
        if (cacheDir.usableSpace < 512L * 1024 * 1024) {
            status = "Zwolnij przynajmniej 512 MB miejsca na telefonie."
            return@with
        }
        val file = File(filesDir, "pending.mp4")
        try {
            val request = MotionPhoneFixture.request(profile)
            val started = SystemClock.elapsedRealtime()
            var lastUpdate = started
            val encoder = AndroidMotionEncoder(applicationContext, profiles)
            val outcome = file.outputStream().use { out ->
                encoder.encode(request, {
                    frameCount = it.encodedFrames
                    status = "Generuję film • $frameCount z 600 klatek"
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 1000) {
                        notifications.notify(41, notification())
                        lastUpdate = now
                    }
                }, { bytes -> withContext(Dispatchers.IO) { out.write(bytes) } }, { check(it.isNotEmpty()) })
            }
            if (outcome !is MotionLocalEncodeOutcome.Succeeded) {
                status = "Eksport nie powiódł się. Sprawdź temperaturę telefonu i spróbuj ponownie."
                report += "\n" + ((outcome as? MotionLocalEncodeOutcome.Failed)?.code ?: "cancelled")
                return@with
            }
            val seconds = (SystemClock.elapsedRealtime() - started) / 1000
            report += if (encoder.usedSurface) " • GPU" else " • YUV"
            status = "Sprawdzam obraz i zgodność klatek…"
            notifications.notify(41, notification())
            val quality = withContext(Dispatchers.Default) { MotionPhoneFixture.checkFrames(this@Mp4RenderService, request, file) }
            currentCoroutineContext().ensureActive()
            report += "\n${profile.width} × ${profile.height} • 600 klatek • 60 kl./s\nH.264 • bez audio • ${file.length() / 1024} KiB\nCzas eksportu: $seconds s • min. PSNR: ${quality.toInt()} dB"
            val target = destination(this@Mp4RenderService)
            check(file.renameTo(target))
            result = target
            status = "Film gotowy. Możesz go zapisać lub udostępnić."
        } finally { file.delete() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
