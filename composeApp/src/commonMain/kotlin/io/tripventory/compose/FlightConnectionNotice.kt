package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
)

// Pair the full history before applying list filters. Hiding a leg must never create a new connection.
internal fun flightConnections(
    flights: List<SavedFlightOption>,
    airports: Map<String, AirportSnapshotEntryDto>,
): Map<String, FlightConnection> {
    val legs = flights.mapNotNull { it.plannedConnectionLeg() }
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
        a.id to FlightConnection(key, onward, risk.layoverMinutes, message)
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
internal fun FlightConnectionNotice(connection: FlightConnection, cache: OfflineReadCache, strings: UiStrings) {
    val key = connection.key
    val focus = LocalFocusManager.current
    var accepted by remember(cache, key) { mutableStateOf(key in cache.acceptances()) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("connection-risk-${key.inboundId}"),
        shape = RoundedCornerShape(14.dp),
        color = if (accepted) MaterialTheme.colorScheme.surfaceVariant else TripventorySemanticColors.warningContainer,
        contentColor = if (accepted) MaterialTheme.colorScheme.onSurfaceVariant else TripventorySemanticColors.onWarningContainer,
        border = if (accepted) null else BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = if (accepted) 0.dp else 12.dp)) {
            if (!accepted) {
                Text(
                    strings.text(connection.message, connection.onward, key.from, connection.minutes, key.to),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            TextButton(
                onClick = {
                    focus.clearFocus()
                    if (cache.setAccepted(key, !accepted)) accepted = !accepted
                },
                colors = ButtonDefaults.textButtonColors(contentColor = if (accepted)
                    MaterialTheme.colorScheme.primary else TripventorySemanticColors.onWarningContainer),
                modifier = Modifier.testTag("connection-${if (accepted) "undo" else "accept"}-${key.inboundId}"),
            ) {
                Text(if (accepted) strings.text(UiTextAviation.CONNECTION_ACCEPTED, connection.onward) +
                    " · " + strings.text(UiTextAviation.CONNECTION_UNDO) else strings.text(UiTextAviation.CONNECTION_ACCEPT))
            }
        }
    }
}
