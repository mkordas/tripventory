package io.tripventory.android

import java.util.concurrent.atomic.AtomicInteger

/** A permission decision may arrive after Stop, or after a new Start. Never reuse its request code. */
internal class PendingGpsPermission {
    private data class Request(val code: Int, val resume: (Boolean) -> Unit)
    private var pending: Request? = null
    val isPending: Boolean get() = pending != null

    fun begin(callback: (Boolean) -> Unit): Int? {
        if (isPending) return null
        val code = nextCode.getAndIncrement()
        // Separate from the app's fixed 64xx request codes; stay within Android's 16-bit range.
        if (code !in 20_000..60_000) return null
        pending = Request(code, callback)
        return code
    }

    fun complete(code: Int, granted: Boolean) {
        val request = pending?.takeIf { it.code == code } ?: return
        pending = null
        request.resume(granted)
    }

    fun cancel() { pending = null }

    companion object {
        // Survives Activity recreation within the process, so old results cannot be mistaken for new ones.
        private val nextCode = AtomicInteger(20_000)
    }
}

/** The optional app-wide battery exemption belongs to the newest explicit Start.
 *  Until the service is accepted and a fresh sample arrives, its prompt is not eligible. */
internal class RecordingPromptGate {
    private var next = 0L
    private var active: Long? = null
    private var startedAt: Long? = null
    private var claimed = false

    fun begin(): Long = (++next).also {
        active = it
        startedAt = null
        claimed = false
    }

    fun isCurrent(token: Long): Boolean = active == token

    fun recordingStarted(token: Long, elapsedMillis: Long) {
        if (isCurrent(token)) startedAt = elapsedMillis
    }

    fun claimFreshSample(token: Long, elapsedMillis: Long, ageMillis: Long?): Boolean {
        val start = startedAt ?: return false
        if (!isCurrent(token) || claimed || elapsedMillis < start || ageMillis == null ||
            ageMillis !in 0L..(elapsedMillis - start)) return false
        claimed = true
        return true
    }

    fun stop(token: Long) {
        if (!isCurrent(token)) return
        active = null
        startedAt = null
        claimed = false
    }
}
