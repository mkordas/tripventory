package io.tripventory.compose.flight.share

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platform.setFlightQrBrightnessBoost
import io.tripventory.shared.api.FlightShareSessionDto
import io.tripventory.shared.flight.share.QrCodeMatrix
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

/** High-contrast standards-compliant QR plate with crisp quiet zone and zero embedded branding. */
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
    onStartNearby: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var bright by remember { mutableStateOf(false) }
    DisposableEffect(bright) {
        if (bright) setFlightQrBrightnessBoost(true)
        onDispose { setFlightQrBrightnessBoost(false) }
    }
    var remainingSeconds by remember(session.admissionExpiresAt) {
        mutableLongStateOf(remainingSecondsUntil(session.admissionExpiresAt))
    }
    LaunchedEffect(session.admissionExpiresAt) {
        while (remainingSeconds > 0L) {
            delay(1000L)
            remainingSeconds = remainingSecondsUntil(session.admissionExpiresAt)
        }
    }
    val countdown = formatMmSs(remainingSeconds)
    val route = session.legs.firstOrNull()?.let { "${it.originIata} → ${session.legs.last().destinationIata}" }.orEmpty()
    val payload = session.qrPayload ?: session.shareUrl ?: session.shortCode.orEmpty()

    Column(
        modifier = modifier.fillMaxWidth().testTag("fly-qr-host-panel"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            listOfNotNull(route.takeIf { it.isNotBlank() }, session.senderDisplayName?.takeIf { it.isNotBlank() }).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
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
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                strings.text(UiTextFlyTogether.QR_EXPIRES_IN, countdown),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("fly-qr-countdown"),
            )
            Text(
                strings.text(UiTextFlyTogether.QR_ACCEPTED, session.acceptedCount),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("fly-qr-accepted-count"),
            )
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
                onClick = onRenew,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-qr-renew"),
            ) { Text(strings.text(UiTextFlyTogether.QR_RENEW)) }
            OutlinedButton(
                onClick = onEnd,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-qr-end"),
            ) { Text(strings.text(UiTextFlyTogether.QR_END)) }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { bright = !bright }, modifier = Modifier.testTag("fly-qr-brightness")) {
                Text(strings.text(UiTextFlyTogether.QR_BRIGHTNESS))
            }
            if (onStartNearby != null) {
                TextButton(onClick = onStartNearby, modifier = Modifier.testTag("fly-qr-nearby")) {
                    Text(strings.text(UiTextFlyTogether.NEARBY))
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

private fun remainingSecondsUntil(iso: String?): Long {
    val target = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return 0L
    return (target.epochSeconds - Clock.System.now().epochSeconds).coerceAtLeast(0L)
}

private fun formatMmSs(totalSeconds: Long): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}
