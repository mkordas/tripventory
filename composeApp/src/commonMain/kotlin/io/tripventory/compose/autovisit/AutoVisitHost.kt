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
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.destination
import io.tripventory.compose.explore.LocalInkInMoment
import io.tripventory.compose.explore.enqueueInkInFromAutomaticReceipt
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

/** The signed-in account's engine, for the consent and receipt screens (TV-824). */
val LocalAutoVisitEngine = staticCompositionLocalOf<AutoVisitEngine?> { null }

/** An explicit sign-out also ends monitoring. An expired session does not: the owner may be offline for days. */
internal class AutoVisitAuthProvider(private val delegate: GoogleAuthProvider) : GoogleAuthProvider by delegate {
    override suspend fun signOut() {
        delegate.signOut()
        AutoVisitRuntime.signedOut()
    }
}

/** Runs foreground detection while Explore is open and passes newly queued receipts to [onQueued]. */
@Composable
internal fun AutoVisitSessionEffects(engine: AutoVisitEngine, route: AppRoute, onQueued: suspend () -> Unit) {
    val snapshot by engine.snapshot.collectAsState()
    val source = AutoVisitRuntime.foregroundSource
    val detecting = source != null && snapshot.consent?.foreground == true && route.destination() == AppDestination.EXPLORE
    LaunchedEffect(engine) { engine.resume() }
    LaunchedEffect(engine) { engine.queuedChanges.drop(1).collect {
        onQueued()
        // A clock slightly ahead of the server makes a fresh receipt wait; one more try normally delivers it.
        if (engine.hasQueuedReceipts()) {
            delay(60_000)
            onQueued()
        }
    } }
    DisposableEffect(engine, source, detecting) {
        if (detecting) source?.start { engine.offer(it, AutoVisitTrigger.FOREGROUND) }
        onDispose {
            if (detecting) {
                source?.stop()
                engine.closeSession(AutoVisitTrigger.FOREGROUND)
            }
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
        val catalogue = places.exploreCatalogue(languageTag)
        for (arrival in snapshot.arrivals) {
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
}
