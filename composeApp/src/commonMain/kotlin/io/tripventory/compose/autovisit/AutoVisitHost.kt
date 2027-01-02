package io.tripventory.compose.autovisit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.AppDestination
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.destination
import io.tripventory.compose.explore.InkInMomentController
import io.tripventory.compose.explore.LocalInkInMoment
import io.tripventory.compose.explore.enqueueInkInFromAutomaticReceipt
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The signed-in account's engine, for the consent and receipt screens (TV-824). */
val LocalAutoVisitEngine = staticCompositionLocalOf<AutoVisitEngine?> { null }

/**
 * An explicit sign-out ends monitoring before anything else, so a slow or interrupted logout request cannot leave it
 * running. An expired session does not end it: the owner may be offline for days.
 */
internal class AutoVisitAuthProvider(private val delegate: GoogleAuthProvider) : GoogleAuthProvider by delegate {
    override suspend fun signOut() {
        io.tripventory.compose.NativePulsePlans.show(emptyList())
        try {
            AutoVisitRuntime.signedOut()
        } finally {
            delegate.signOut()
        }
    }
}

/** Runs foreground detection while Explore is open and passes newly queued receipts to [onQueued]. */
@Composable
internal fun AutoVisitSessionEffects(engine: AutoVisitEngine, route: AppRoute, onQueued: suspend () -> Unit) {
    val snapshot by engine.snapshot.collectAsState()
    val source = AutoVisitRuntime.foregroundSource
    val detecting = source != null && snapshot.consent?.foreground == true && route.destination() == AppDestination.EXPLORE
    LaunchedEffect(engine) { engine.resumeOrRetryLater() }
    LaunchedEffect(engine) { forwardQueuedChanges(engine, onQueued) }
    val captureConsent = snapshot.consent
    DisposableEffect(engine, source, detecting, captureConsent?.epochId, captureConsent?.revision) {
        val active = MutableStateFlow(detecting)
        if (detecting) source?.start { sample, sourceAllowed ->
            engine.offer(sample, AutoVisitTrigger.FOREGROUND) {
                sourceAllowed() && active.value && engine.snapshot.value.consent.sameForegroundGrant(captureConsent)
            }
        }
        onDispose {
            active.value = false
            if (detecting) {
                source?.stop()
                engine.closeSession(AutoVisitTrigger.FOREGROUND)
            }
        }
    }
}

/** Synchronizes after every change at once; a later change, such as a revocation, never waits for the retry. */
internal suspend fun forwardQueuedChanges(engine: AutoVisitEngine, onQueued: suspend () -> Unit) = coroutineScope {
    var retry: Job? = null
    engine.queuedChanges.drop(1).collect {
        retry?.cancel()
        onQueued()
        // A clock slightly ahead of the server makes a fresh receipt wait; one more try normally delivers it.
        if (engine.hasQueuedReceipts()) retry = launch {
            delay(60_000)
            onQueued()
        }
    }
}

/** Hands each first server acceptance to the ink-in moment once (TV-881). */
@Composable
internal fun AutoVisitArrivalEffect(places: PlaceOfflineCatalogue, languageTag: String) {
    val engine = LocalAutoVisitEngine.current ?: return
    val controller = LocalInkInMoment.current ?: return
    val strings = LocalUiStrings.current
    val snapshot by engine.snapshot.collectAsState()
    LaunchedEffect(engine, controller, snapshot.arrivals) {
        if (snapshot.arrivals.isEmpty()) return@LaunchedEffect
        deliverArrivals(engine, controller, strings, places.exploreCatalogue(languageTag))
    }
}

internal fun deliverArrivals(engine: AutoVisitEngine, controller: InkInMomentController, strings: UiStrings, catalogue: ExploreCatalogue?) {
    for (arrival in engine.snapshot.value.arrivals) {
        // Consume first: a second effect for the same arrival must never celebrate it again.
        if (!engine.consumeArrival(arrival.detectionId)) continue
        val place = catalogue?.index?.findById(arrival.placeId) ?: continue
        enqueueInkInFromAutomaticReceipt(
            controller = controller,
            entityType = "ATTRACTION",
            // Receipts are sealed only for places without a visit; the queued receipt itself already inks the map.
            priorInk = InkState.GHOST,
            placeId = place.id,
            placeName = place.name,
            artKey = place.artKey,
            categoryCode = place.categoryCode,
            visit = VisitEpisodeDto(
                id = arrival.visitId,
                activityId = arrival.activityId,
                geoEntityId = arrival.placeId,
                placeName = place.name,
                precision = "EXACT_DAY",
                startsOn = arrival.localDate,
                endsOn = arrival.localDate,
                source = "GPS_AUTOMATIC",
                rowVersion = 0,
            ),
            undatedLabel = strings.text(UiTextEntity.CHECKIN_UNDATED),
            todayLabel = strings.text(UiTextEntity.CHECKIN_TODAY),
            monthName = strings::shortMonthName,
        )
    }
}
