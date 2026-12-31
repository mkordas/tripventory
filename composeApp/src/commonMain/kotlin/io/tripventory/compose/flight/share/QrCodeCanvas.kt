package io.tripventory.compose.flight.share

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platform.setFlightQrBrightnessBoost
import io.tripventory.shared.api.FlightShareSessionDto
import io.tripventory.shared.api.HostJoinRequestDto
import io.tripventory.shared.flight.share.QrCodeMatrix
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

/** High-contrast standards-compliant QR plate with crisp quiet zone, pixel-snapped modules, and zero embedded branding. */
@Composable
internal fun QrCodePlate(
    payload: String,
    modifier: Modifier = Modifier,
    size: Dp = 220.dp,
    quietZoneModules: Int = 4,
) {
    val matrix = remember(payload) { runCatching { QrCodeMatrix.encode(payload) }.getOrNull() }
    Surface(
        modifier = modifier
            .size(size)
            .testTag("fly-qr-plate")
            .semantics { contentDescription = "QR code" },
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        shadowElevation = 2.dp,
    ) {
        if (matrix != null) {
            Canvas(Modifier.size(size).padding(4.dp)) {
                val total = matrix.size + quietZoneModules * 2
                val cell = this.size.minDimension / total
                val dark = Color(0xFF101522)
                for (y in 0 until matrix.size) {
                    val y0 = ((y + quietZoneModules) * cell).roundToInt().toFloat()
                    val y1 = ((y + 1 + quietZoneModules) * cell).roundToInt().toFloat()
                    for (x in 0 until matrix.size) {
                        if (matrix.get(x, y)) {
                            val x0 = ((x + quietZoneModules) * cell).roundToInt().toFloat()
                            val x1 = ((x + 1 + quietZoneModules) * cell).roundToInt().toFloat()
                            drawRect(
                                color = dark,
                                topLeft = Offset(x0, y0),
                                size = Size((x1 - x0).coerceAtLeast(1f), (y1 - y0).coerceAtLeast(1f)),
                            )
                        }
                    }
                }
            }
        } else {
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                Text("QR", color = Color(0xFF101522), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun FlightQrHostPanel(
    session: FlightShareSessionDto,
    strings: UiStrings,
    onRenew: () -> Unit,
    onEnd: () -> Unit,
    liveStatus: String = session.status,
    liveAcceptedCount: Int = session.acceptedCount,
    liveJoinRequests: List<HostJoinRequestDto> = emptyList(),
    onDecideJoinRequest: ((String, Boolean) -> Unit)? = null,
    onStartNearby: (() -> Unit)? = null,
    busy: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var bright by remember { mutableStateOf(false) }
    var remainingSeconds by remember(session.admissionExpiresAt) {
        mutableLongStateOf(remainingSecondsUntil(session.admissionExpiresAt))
    }
    val expired = remainingSeconds <= 0L || liveStatus != "ACTIVE"
    DisposableEffect(bright, expired) {
        val activeBoost = bright && !expired
        setFlightQrBrightnessBoost(activeBoost)
        onDispose { setFlightQrBrightnessBoost(false) }
    }
    LaunchedEffect(session.admissionExpiresAt) {
        remainingSeconds = remainingSecondsUntil(session.admissionExpiresAt)
        while (remainingSeconds > 0L) {
            delay(1000L)
            remainingSeconds = remainingSecondsUntil(session.admissionExpiresAt)
        }
    }
    val countdown = formatMmSs(remainingSeconds)
    val firstLeg = session.legs.firstOrNull()
    val lastLeg = session.legs.lastOrNull()
    val route = firstLeg?.let { "${it.originIata} → ${lastLeg?.destinationIata ?: it.destinationIata}" }.orEmpty()
    val flightNo = firstLeg?.flightNumber?.takeIf { it.isNotBlank() }
    val localDate = firstLeg?.scheduledDepartureLocal?.take(10)?.let { formatLocalizedShortDate(it, strings.language.code) }
    val senderLabel = session.senderDisplayName?.takeIf { it.isNotBlank() && !it.equals("Traveller", ignoreCase = true) }
    val headerLine = listOfNotNull(flightNo, route.takeIf { it.isNotBlank() }, localDate).joinToString(" · ")
    val payload = session.qrPayload ?: session.shareUrl ?: session.shortCode.orEmpty()

    Column(
        modifier = modifier.fillMaxWidth().testTag("fly-qr-host-panel"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (headerLine.isNotBlank()) {
                Text(
                    headerLine,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("fly-qr-flight-header"),
                )
            }
            if (senderLabel != null) {
                Text(
                    senderLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (expired) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().testTag("fly-qr-expired-state"),
            ) {
                Column(
                    Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        strings.text(UiTextFlyTogether.QR_EXPIRED),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TripventorySemanticColors.warning,
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        enabled = !busy,
                        onClick = onRenew,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("fly-qr-renew-expired"),
                    ) { Text(strings.text(UiTextFlyTogether.QR_RENEW)) }
                }
            }
        } else {
            if (payload.isNotBlank()) {
                QrCodePlate(payload = payload, size = 224.dp)
            }
            session.shortCode?.let { code ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.testTag("fly-qr-short-code"),
                ) {
                    Column(
                        Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            strings.text(UiTextFlyTogether.QR_CODE_LABEL),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            code,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 2.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!expired) {
                Text(
                    strings.text(UiTextFlyTogether.QR_EXPIRES_IN, countdown),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("fly-qr-countdown"),
                )
            }
            Text(
                strings.text(UiTextFlyTogether.QR_ACCEPTED, liveAcceptedCount),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("fly-qr-accepted-count"),
            )
        }
        // Inline host approvals so the host never has to leave the QR screen.
        if (liveJoinRequests.isNotEmpty() && onDecideJoinRequest != null) {
            Column(
                Modifier.fillMaxWidth().testTag("fly-qr-inline-approvals"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    strings.text(UiTextFlyTogether.INBOX_REQUESTS_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                liveJoinRequests.forEach { req ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().testTag("fly-qr-request-${req.requestId}"),
                    ) {
                        Row(
                            Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompanionAvatarCircle(req.requesterInitials, "blue", size = 32.dp)
                            Column(Modifier.weight(1f)) {
                                Text(req.requesterName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                req.matchLabel?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TextButton(enabled = !busy, onClick = { onDecideJoinRequest(req.requestId, false) }) {
                                Text(strings.text(UiTextFlyTogether.INBOX_REJECT))
                            }
                            Button(enabled = !busy, onClick = { onDecideJoinRequest(req.requestId, true) }) {
                                Text(strings.text(UiTextFlyTogether.INBOX_APPROVE))
                            }
                        }
                    }
                }
            }
        }
        Text(
            strings.text(UiTextFlyTogether.QR_SUBTITLE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                enabled = !busy,
                onClick = onRenew,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-qr-renew"),
            ) { Text(strings.text(UiTextFlyTogether.QR_RENEW)) }
            OutlinedButton(
                enabled = !busy,
                onClick = onEnd,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-qr-end"),
            ) { Text(strings.text(UiTextFlyTogether.QR_END)) }
        }
        if (!expired) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (io.tripventory.compose.platform.flightNearbySupported()) TextButton(onClick = { bright = !bright }, modifier = Modifier.testTag("fly-qr-brightness")) {
                    Text(strings.text(UiTextFlyTogether.QR_BRIGHTNESS))
                }
                if (onStartNearby != null && io.tripventory.compose.platform.flightNearbySupported()) {
                    TextButton(enabled = !busy, onClick = onStartNearby, modifier = Modifier.testTag("fly-qr-nearby")) {
                        Text(strings.text(UiTextFlyTogether.NEARBY))
                    }
                }
            }
        }
        Text(
            strings.text(UiTextFlyTogether.QR_END_NOTE),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

internal fun remainingSecondsUntil(isoUtc: String?): Long {
    if (isoUtc.isNullOrBlank()) return 0L
    val target = runCatching { Instant.parse(isoUtc) }.getOrNull() ?: return 0L
    return (target.epochSeconds - Clock.System.now().epochSeconds).coerceAtLeast(0L)
}

internal fun formatMmSs(totalSeconds: Long): String {
    val m = (totalSeconds / 60L).coerceAtLeast(0L)
    val s = (totalSeconds % 60L).coerceAtLeast(0L)
    return "${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
}

internal fun formatLocalizedShortDate(isoDate: String, languageCode: String): String? {
    val parts = isoDate.take(10).split("-")
    if (parts.size != 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    val day = parts[2].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
    return when (languageCode.lowercase().take(2)) {
        "pl" -> {
            val m = listOf("sty", "lut", "mar", "kwi", "maj", "cze", "lip", "sie", "wrz", "paź", "lis", "gru")[month - 1]
            "$day $m $year"
        }
        "de" -> {
            val m = listOf("Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sep.", "Okt.", "Nov.", "Dez.")[month - 1]
            "$day. $m $year"
        }
        "es" -> {
            val m = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")[month - 1]
            "$day $m $year"
        }
        "fr" -> {
            val m = listOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc.")[month - 1]
            "$day $m $year"
        }
        "it" -> {
            val m = listOf("gen", "feb", "mar", "apr", "mag", "giu", "lug", "ago", "set", "ott", "nov", "dic")[month - 1]
            "$day $m $year"
        }
        "pt" -> {
            val m = listOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")[month - 1]
            "$day $m $year"
        }
        else -> {
            val m = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[month - 1]
            "$m $day, $year"
        }
    }
}
