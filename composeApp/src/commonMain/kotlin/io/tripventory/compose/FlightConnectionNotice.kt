package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.plannedConnectionLeg
import io.tripventory.shared.flight.ConnectionAnalyzer
import io.tripventory.shared.flight.ConnectionPlace
import io.tripventory.shared.flight.ConnectionRiskKind
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
internal data class ConnectionAcceptance(
    val inboundId: String,
    val outboundId: String,
    val arrival: Long,
    val departure: Long,
    val from: String,
    val to: String,
    val kind: String,
)

internal data class FlightConnection(
    val key: ConnectionAcceptance,
    val onward: String,
    val minutes: Long,
    val message: String,
    val estimated: Boolean = false,
)

// Pair the full history before applying list filters. Hiding a leg must never create a new connection.
internal fun flightConnections(
    flights: List<SavedFlightOption>,
    airports: Map<String, AirportSnapshotEntryDto>,
    arrivals: Map<String, Long> = emptyMap(),
): Map<String, FlightConnection> {
    val legs = flights.mapNotNull { flight ->
        val leg = flight.plannedConnectionLeg() ?: return@mapNotNull null
        val revised = arrivals[flight.id]?.takeIf { flight.actualArrivalLocal == null && it > (leg.departureUtcMillis ?: Long.MAX_VALUE) }
        if (revised != null) leg.copy(arrivalUtcMillis = revised) else leg
    }
    if (legs.size < 2) return emptyMap()
    val places = legs.flatMap { listOf(it.originIata.uppercase(), it.destinationIata.uppercase()) }
        .distinct().mapNotNull { code ->
            airports[code]?.let { code to ConnectionPlace(code, it.cityName, it.countryName) }
        }.toMap()
    val byId = legs.associateBy { it.id }
    val numbers = flights.associate { it.id to it.flightNumber }
    return ConnectionAnalyzer.analyze(legs, places).associate { risk ->
        val a = byId.getValue(risk.inboundId)
        val b = byId.getValue(risk.outboundId)
        val key = ConnectionAcceptance(a.id, b.id, requireNotNull(a.arrivalUtcMillis), requireNotNull(b.departureUtcMillis),
            a.destinationIata, b.originIata, risk.kind.name)
        val message = if (key.departure < key.arrival) UiTextAviation.CONNECTION_OVERLAP else when (risk.kind) {
            ConnectionRiskKind.TIGHT_DOMESTIC -> UiTextAviation.CONNECTION_TIGHT_DOMESTIC
            ConnectionRiskKind.TIGHT_INTERNATIONAL -> UiTextAviation.CONNECTION_TIGHT_INTERNATIONAL
            ConnectionRiskKind.CO_TERMINAL_TRANSFER -> UiTextAviation.CONNECTION_TRANSFER
        }
        val onward = numbers.getValue(b.id).ifBlank { "${b.originIata} → ${b.destinationIata}" }
        a.id to FlightConnection(key, onward, risk.layoverMinutes, message, a.arrivalUtcMillis == arrivals[a.id])
    }
}

private val serializer = ListSerializer(ConnectionAcceptance.serializer())

internal fun OfflineReadCache.acceptances() = load(OfflineReadCache.KEY_CONNECTION_ACCEPTANCES, serializer).orEmpty()

internal fun OfflineReadCache.setAccepted(key: ConnectionAcceptance, accepted: Boolean): Boolean {
    val others = acceptances().filterNot { it.inboundId == key.inboundId }
    val next = if (accepted) listOf(key) + others else others
    return save(OfflineReadCache.KEY_CONNECTION_ACCEPTANCES, serializer, next.take(200)) == LocalWriteResult.Stored
}

@Composable
internal fun FlightConnectionNotice(connection: FlightConnection, cache: OfflineReadCache, strings: UiStrings, openFlight: (String) -> Unit) {
    val key = connection.key
    val focus = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    var accepted by remember(cache, key, connection.estimated) { mutableStateOf(!connection.estimated && key in cache.acceptances()) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("connection-risk-${key.inboundId}"),
        shape = RoundedCornerShape(16.dp),
        color = if (accepted) MaterialTheme.colorScheme.surfaceVariant else TripventorySemanticColors.warningContainer,
        contentColor = if (accepted) MaterialTheme.colorScheme.onSurfaceVariant else TripventorySemanticColors.onWarningContainer,
        border = if (accepted) null else BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.6f)),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scaledWidth = maxWidth.value / fontScale
            val wideUnaccepted = scaledWidth >= 520f
            val stackAccepted = scaledWidth < 280f
            // Key each state so Compose discards the previous button's ripple/hover interaction state on toggle.
            key(accepted) {
                if (accepted) {
                    val statusText = strings.text(UiTextAviation.CONNECTION_ACCEPTED, connection.onward)
                    val undoButton: @Composable (PaddingValues) -> Unit = { contentPadding ->
                        TextButton(
                            onClick = {
                                focus.clearFocus()
                                if (connection.estimated || cache.setAccepted(key, false)) accepted = false
                            },
                            contentPadding = contentPadding,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("connection-undo-${key.inboundId}"),
                        ) {
                            Text(strings.text(UiTextAviation.CONNECTION_UNDO), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (stackAccepted) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(statusText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            undoButton(PaddingValues(horizontal = 0.dp, vertical = 8.dp))
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                statusText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            undoButton(PaddingValues(horizontal = 8.dp, vertical = 8.dp))
                        }
                    }
                } else {
                    val source = if (connection.estimated) "AeroDataBox · " + strings.text(
                        io.tripventory.compose.flight.journey.UiTextFlightJourney.SOURCE_ESTIMATED) + " · " else ""
                    val messageText = source + strings.text(connection.message, connection.onward, key.from, connection.minutes, key.to)
                    val acceptButton: @Composable () -> Unit = {
                        TextButton(onClick = { openFlight(key.outboundId) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("pulse-onward-${key.inboundId}")) {
                            Text(connection.onward)
                        }
                        OutlinedButton(
                            onClick = {
                                focus.clearFocus()
                                if (connection.estimated || cache.setAccepted(key, true)) accepted = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = TripventorySemanticColors.warning.copy(alpha = 0.08f),
                                contentColor = TripventorySemanticColors.onWarningContainer,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("connection-accept-${key.inboundId}"),
                        ) {
                            Text(strings.text(UiTextAviation.CONNECTION_ACCEPT), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (wideUnaccepted) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(
                                messageText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            acceptButton()
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                messageText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            acceptButton()
                        }
                    }
                }
            }
        }
    }
}
