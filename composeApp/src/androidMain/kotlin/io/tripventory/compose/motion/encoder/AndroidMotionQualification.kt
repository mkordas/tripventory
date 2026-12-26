package io.tripventory.compose.motion.encoder

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.compose.motion.export.MotionExportPlatformTarget
import io.tripventory.compose.motion.export.MotionExportUnavailableReason
import io.tripventory.compose.motion.export.MotionLocalEncoderCapability
import io.tripventory.shared.domain.motion.MotionOutputProfile
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/** Synthetic-only measurements. No path, encoded bytes, account data or production activation flag. */
data class AndroidMotionMeasurements(
    val encoder: String,
    val frames: Int,
    val bytes: Long,
    val elapsedMs: Long,
    val peakSampledPssKiB: Long,
    val peakThermalStatus: Int,
    val minFreeBytes: Long,
    val maxChannelError: Int,
)

/** Opt-in instrumentation entry point. Production Wrapped remains vector-only. */
object AndroidMotionQualification {
    private val busy = AtomicBoolean()

    fun candidate(): String? = if (Build.VERSION.SDK_INT < 29) null else
        AndroidMotionEncoder(MotionFramePump(MotionOutputProfile.NATIVE_STORY_9_16, 600)).candidate()

    internal fun capability(name: String?) = MotionLocalEncoderCapability(
        platform = MotionExportPlatformTarget.ANDROID,
        qualifiedTarget = false,
        clearanceGranted = false,
        encoderAvailable = name != null,
        supportedProfiles = emptyList(),
        syntheticOnly = true,
        unsupportedReason = if (name == null) MotionExportUnavailableReason.ENCODER_UNAVAILABLE
            else MotionExportUnavailableReason.CLEARANCE_PENDING,
    )

    fun previewOnly(): Boolean = !capability(candidate()).canEncode

    /** Worker thread only. A successful return includes mux, re-read, decode and scratch deletion. */
    @RequiresApi(29)
    fun probe(
        context: Context,
        frames: Int,
        foreground: MotionForegroundState,
        cancelled: () -> Boolean,
        progress: (Int) -> Unit,
    ): AndroidMotionMeasurements {
        check(Looper.myLooper() != Looper.getMainLooper())
        val pump = MotionFramePump(MotionOutputProfile.NATIVE_STORY_9_16, frames)
        val generation = foreground.current.pauseGeneration
        check(busy.compareAndSet(false, true)) { "Qualification already running" }
        try {
            val file = File(context.cacheDir, "motion-avc-synthetic-probe.mp4")
            // Reclaim any scratch left by process death before starting a new probe.
            check(!file.exists() || file.delete())
            val encoder = AndroidMotionEncoder(pump)
            val name = checkNotNull(encoder.candidate()) { "Preview only" }
            val limits = ProbeLimits(context, file, pump)
            fun checkActive() {
                if (cancelled() || Thread.currentThread().isInterrupted || !foreground.canAdvance(generation)) {
                    throw CancellationException("Motion probe cancelled")
                }
                limits.sample()
            }
            checkActive()
            val fixture = CollectorProbe(pump)
            try {
                encoder.encode(
                    name, file, limits.budget.byteLimit, ::checkActive, progress,
                    drawFrame = { fixture.draw(this, it) },
                    inspectFrame = fixture::capture,
                )
                checkActive()
                val error = fixture.verify(file, ::checkActive)
                limits.sample(force = true)
                checkActive()
                return AndroidMotionMeasurements(
                    name, frames, file.length(), SystemClock.elapsedRealtime() - limits.start,
                    limits.peakPss, limits.peakThermal, limits.minFree, error,
                )
            } finally {
                check(!file.exists() || file.delete()) { "Motion scratch cleanup failed" }
            }
        } finally {
            busy.set(false)
        }
    }
}

@RequiresApi(29)
private class ProbeLimits(context: Context, private val file: File, pump: MotionFramePump) {
    private val power = checkNotNull(context.getSystemService(PowerManager::class.java))
    private val memory = checkNotNull(context.getSystemService(ActivityManager::class.java))
    private val info = ActivityManager.MemoryInfo()
    private val directory = checkNotNull(file.parentFile)
    val budget = MotionProbeBudget(pump)
    val start = SystemClock.elapsedRealtime()
    private var nextSample = 0L
    var peakPss = 0L
    var peakThermal = 0
    var minFree = Long.MAX_VALUE

    fun sample(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now < nextSample) return
        nextSample = now + 250
        peakThermal = maxOf(peakThermal, power.currentThermalStatus)
        memory.getMemoryInfo(info)
        val pss = Debug.getPss()
        peakPss = maxOf(peakPss, pss)
        val free = directory.usableSpace
        minFree = minOf(minFree, free)
        budget.checkResources(
            severeThermal = peakThermal >= PowerManager.THERMAL_STATUS_SEVERE,
            lowMemory = info.lowMemory,
            memoryHeadroom = info.availMem - info.threshold,
            pssKiB = pss,
            used = file.length(),
            free = free,
        )
    }
}
