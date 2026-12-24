package io.tripventory.compose.autovisit

import kotlin.time.Clock

/** What a wakeup may ask of the platform. */
interface TravelModeHost {
    /** False once this wakeup belongs to an earlier consent or account; it must then do nothing more. */
    fun accepted(): Boolean

    /** The first missing permission or setting, or null. */
    fun blockedStatus(): TravelModeStatus?

    /** Returns false when the system refuses to start a burst from the background. */
    fun startBurst(endsAtMs: Long): Boolean

    /** Asks for one later wakeup that may be allowed to start the burst; false when that is impossible. */
    fun requestStartRetry(endsAtMs: Long): Boolean

    suspend fun replan()

    fun showStatus(consent: AutoVisitConsent, status: TravelModeStatus, reminder: Boolean = false)
}

/** Decides what a system wakeup may do. The platform only delivers the event and carries out the result. */
class TravelModeWakeups(
    private val engine: AutoVisitEngine,
    private val host: TravelModeHost,
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** Arriving at a place may start one burst; leaving the re-arm region ([rearm]) plans the next regions. */
    suspend fun onRegion(entering: Boolean, rearm: Boolean) {
        if (rearm && !entering) host.replan()
        if (rearm || !entering || host.blockedStatus() != null) return
        val endsAt = engine.tryStartBurst() ?: return
        if (!host.accepted()) return
        if (host.startBurst(endsAt)) return started()
        // Shown as paused until the retry succeeds, because its location may never arrive.
        val waiting = host.requestStartRetry(endsAt)
        refused()
        if (waiting && host.accepted()) engine.holdBurstForRetry()
    }

    suspend fun onRetry(endsAtMs: Long) {
        if (host.blockedStatus() != null) return engine.endBurst()
        if (activeConsent() == null || endsAtMs <= clockMs()) return
        engine.holdBurst(endsAtMs) // Before the start: a burst that ends at once must be able to release it.
        if (!host.accepted()) return
        if (host.startBurst(endsAtMs)) started() else refused()
    }

    suspend fun onReminder() {
        host.replan()
        val consent = activeConsent()?.takeIf { it.untilOff } ?: return
        show(consent, engine.shownStatus(), reminder = true)
    }

    /** Android 14+ lets people swipe the status away. Travel Mode never runs unseen, so it returns until "Turn off". */
    suspend fun onStatusDismissed() {
        show(activeConsent() ?: return, engine.shownStatus())
    }

    private suspend fun started() {
        val consent = activeConsent() ?: return
        val status = engine.statusBeforeRefusal() ?: return
        engine.reportTravelMode(status)
        show(consent, status)
    }

    private suspend fun refused() {
        if (!host.accepted()) return
        engine.endBurst()
        val consent = activeConsent() ?: return
        engine.reportTravelMode(TravelModeStatus.BACKGROUND_START_DENIED)
        show(consent, TravelModeStatus.BACKGROUND_START_DENIED)
    }

    private fun activeConsent() = engine.snapshot.value.consent?.takeIf { it.travelModeActive(clockMs()) }

    private fun show(consent: AutoVisitConsent, status: TravelModeStatus, reminder: Boolean = false) {
        if (host.accepted() && AutoVisitRuntime.stillWanted(engine, consent)) host.showStatus(consent, status, reminder)
    }
}
