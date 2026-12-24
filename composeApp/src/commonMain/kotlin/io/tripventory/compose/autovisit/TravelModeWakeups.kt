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
        val endsAt = engine.tryStartBurst(host::accepted) ?: return
        if (host.startBurst(endsAt)) return started()
        // Shown as paused until the retry succeeds, because its location may never arrive.
        val waiting = host.requestStartRetry(endsAt)
        onStartRefused()
        if (waiting) engine.holdBurstForRetry(host::accepted)
    }

    suspend fun onRetry(endsAtMs: Long) {
        if (host.blockedStatus() != null) return engine.endBurst()
        if (activeConsent() == null || endsAtMs <= clockMs()) return
        // Before the start: a burst that ends at once must be able to release it.
        if (!engine.holdBurst(endsAtMs, host::accepted)) return
        if (host.startBurst(endsAtMs)) started() else onStartRefused()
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
        show(consent, engine.reportStarted() ?: return)
    }

    /** The system refused the start, at once or when the service tried to enter the foreground. */
    suspend fun onStartRefused() {
        if (!host.accepted()) return
        engine.endBurst()
        val consent = activeConsent() ?: return
        engine.reportTravelMode(TravelModeStatus.BACKGROUND_START_DENIED)
        show(consent, engine.shownStatus())
    }

    private fun activeConsent() = engine.snapshot.value.consent?.takeIf { it.travelModeActive(clockMs()) }

    private fun show(consent: AutoVisitConsent, status: TravelModeStatus, reminder: Boolean = false) {
        if (host.accepted() && AutoVisitRuntime.stillWanted(engine, consent)) host.showStatus(consent, status, reminder)
    }
}

/** What the platform registered for one consent. A process that ends during a change can leave an earlier one behind. */
data class TravelModeBinding(val account: String, val consent: AutoVisitConsent) {
    fun encoded() = "$account:${consent.epochId}:${consent.revision}:${consent.backgroundEndsAtMs}"

    companion object {
        /**
         * "Turn off" stops Travel Mode whenever it belongs to [account], also when the registered consent is an earlier
         * one: a tap must never restart monitoring. Only a late tap from another account is refused.
         */
        fun mayTurnOff(account: String, token: String?, registeredToken: String?, registeredBinding: String?): Boolean =
            token.isNullOrBlank() ||
                (token == registeredToken && registeredBinding?.split(':')?.dropLast(3)?.joinToString(":") == account)
    }
}
