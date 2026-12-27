package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.russhwolf.settings.Settings
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

// Kept out of App.kt, which has a size guardrail (docs/architecture/STATIC_DATA_STORAGE.md).

private const val AIRPORT_REFRESH_DELAY_MS = 8_000L
private const val AIRPORT_REFRESH_TIMEOUT_MS = 90_000L

/** Public reference data, shared by all accounts. Lazy: nothing is read or parsed until the first offline search. */
@Composable
internal fun rememberAirportCatalogue(api: FlightApi, preferences: Settings): AirportOfflineCatalogue = remember(api) {
    val store = AirportLocalStore(previewReferenceStorage(OfflineStorageProvider.cacheStorage(SettingsCacheStorage(preferences))))
    AirportOfflineCatalogue(store, AirportCatalogSync({ known -> api.airportSnapshot(known) }, store))
}

@Composable
internal fun rememberAirportCatalogueRefresh(
    catalogue: AirportOfflineCatalogue,
    accountNamespace: String,
    previewScoped: Boolean,
    immediateWhenMissing: Boolean
): Boolean {
    val urgent by rememberUpdatedState(immediateWhenMissing)
    var pending by remember(catalogue, accountNamespace, previewScoped) { mutableStateOf(true) }
    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(catalogue, accountNamespace, previewScoped, disconnected) {
        pending = !disconnected
        if (disconnected) return@LaunchedEffect
        catalogue.refreshForSession(previewScoped, snapshotFlow { urgent }) { pending = it }
    }
    return pending
}

/** Urgency may end the delay early, but never cancels a download as Overview loads saved flights. */
internal suspend fun AirportOfflineCatalogue.refreshForSession(
    previewScoped: Boolean, urgency: Flow<Boolean>, pending: (Boolean) -> Unit
) {
    try {
        val available = isAvailable()
        if (previewScoped && available) return
        if (available) delay(AIRPORT_REFRESH_DELAY_MS)
        else withTimeoutOrNull(AIRPORT_REFRESH_DELAY_MS) { urgency.first { it } }
        while (true) {
            bestEffort { withTimeout(AIRPORT_REFRESH_TIMEOUT_MS) { refresh() } }
            if (isAvailable()) return
            // Offline on startup. Retry only on fresh demand, never in a tight loop.
            pending(false)
            urgency.drop(1).first { it }
            if (isAvailable()) return
            pending(true)
        }
    } finally {
        pending(false)
    }
}

internal suspend fun AirportOfflineCatalogue.searchOptions(query: String): List<AirportOption> =
    runCatching { search(query) }.getOrDefault(emptyList()).mapNotNull { it.toOption() }

private fun AirportSnapshotEntryDto.toOption(): AirportOption? = AirportOption(iataCode, name, cityName, countryName)
    .takeIf { iataCode.matches(Regex("[A-Z0-9]{3}")) }

internal suspend fun OfflineOutbox.enqueueManualFlight(flight: ManualFlightDto, clientMutationId: String): PendingMutation {
    val payload = Json.encodeToString(ManualFlightOfflinePayload(flight))
    fun matches(mutation: PendingMutation) = mutation.mutationType == "FLIGHT_MANUAL_CREATE" && mutation.payloadJson == payload
    val mutation = try {
        enqueue("FLIGHT_MANUAL_CREATE", payload, Clock.System.now().toEpochMilliseconds(), clientMutationId = clientMutationId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        // A storage implementation may throw after persisting. Confirm the exact durable entry.
        val existing = try {
            pendingById(clientMutationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        existing?.takeIf(::matches) ?: throw error
    }
    check(matches(mutation)) { "Manual flight mutation identity mismatch" }
    return mutation
}

/** An airport visit is stored for the airport only: no stay group, so nothing propagates to a city or country. */
internal suspend fun OfflineOutbox.enqueueAirportVisit(airport: AirportSnapshotEntryDto, date: String) {
    enqueue(
        mutationType = "VISIT_CREATE",
        payloadJson = Json.encodeToString(VisitCreateOfflinePayload(CreateVisitRequestDto(airport.geoEntityId, "EXACT_DAY", date, date))),
        createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
    )
}

/**
 * Offline-first host for the capture panel: an edit is queued on the device at once, then [afterQueued] refreshes the
 * pending list and syncs in the background, so a weak connection never blocks the user.
 */
@Composable
internal fun OfflineAirportCaptureHost(
    catalogue: AirportOfflineCatalogue,
    outbox: OfflineOutbox,
    strings: UiStrings,
    api: FlightApi? = null,
    funnelTelemetry: FunnelTelemetryController? = null,
    syncManualFlight: (suspend (String) -> Boolean)? = null,
    afterQueued: suspend () -> Unit
) {
    // The form, any retry ID, and its effects belong to this exact account outbox.
    key(outbox) {
        val scope = rememberCoroutineScope()
        var notice by remember { mutableStateOf<String?>(null) }
        fun queue(done: String, enqueue: suspend () -> Unit) {
            scope.launch {
                try {
                    enqueue()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notice = strings.text(UiText.GENERIC_ERROR)
                    return@launch
                }
                notice = done
                afterQueued()
            }
        }
        OfflineAirportCapturePanel(
            catalogue, notice, outbox::newClientMutationId,
            { flight, clientMutationId ->
                notice = null
                val epoch = funnelTelemetry?.captureOnboardingFactEpoch()
                val mutation = try {
                    outbox.enqueueManualFlight(flight, clientMutationId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (mutation == null) {
                    false
                } else {
                    notice = strings.text(UiTextAviation.MF_SAVED_QUEUED)
                    // Local durability is the acknowledgement. A later sync failure
                    // must not make the user submit this already queued flight again.
                    scope.launch {
                        try {
                            if (epoch != null && syncManualFlight != null) {
                                val confirmed = syncManualFlight(mutation.clientMutationId)
                                funnelTelemetry?.onManualFlightCommitSucceeded(epoch, confirmed)
                            } else afterQueued()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // The durable queue remains authoritative; background sync can retry.
                        }
                    }
                    true
                }
            },
            { airport, date -> queue(strings.text(UiTextAviation.MF_VISIT_SAVED_QUEUED)) { outbox.enqueueAirportVisit(airport, date) } },
            api
        )
    }
}
