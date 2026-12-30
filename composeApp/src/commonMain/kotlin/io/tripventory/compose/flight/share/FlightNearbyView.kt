package io.tripventory.compose.flight.share

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platform.DiscoveredNearbyHost
import io.tripventory.compose.platform.FlightNearbyLifecycleBridge
import io.tripventory.compose.platform.NearbyRadioStatus
import io.tripventory.compose.platform.flightNearbySupported
import io.tripventory.compose.platform.startFlightNearbyAdvertising
import io.tripventory.compose.platform.startFlightNearbyScanning
import io.tripventory.compose.platform.stopFlightNearbyAdvertising
import io.tripventory.compose.platform.stopFlightNearbyScanning
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.shared.api.JoinByCodeRequestDto
import io.tripventory.shared.api.NearbySessionStateDto
import io.tripventory.shared.flight.share.NearbyMatchSymbol
import kotlinx.coroutines.launch

/** Crisp geometric emblem for Nearby matching (never relies on color alone). */
@Composable
internal fun NearbySymbolGlyph(symbolKey: String?, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val accent = TripventorySemanticColors.success
    Canvas(modifier.size(32.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.36f
        val symbol = NearbyMatchSymbol.byKey(symbolKey)
        val path = Path()
        when (symbol) {
            NearbyMatchSymbol.KITE -> {
                path.moveTo(cx, cy - r); path.lineTo(cx + r * 0.78f, cy); path.lineTo(cx, cy + r); path.lineTo(cx - r * 0.78f, cy); path.close()
                drawPath(path, color = color.copy(alpha = 0.25f))
                drawPath(path, color = color, style = Stroke(width = 2.5f))
            }
            NearbyMatchSymbol.COMPASS -> {
                drawCircle(color, radius = r, center = Offset(cx, cy), style = Stroke(width = 2.5f))
                path.moveTo(cx, cy - r * 0.7f); path.lineTo(cx + r * 0.25f, cy); path.lineTo(cx, cy + r * 0.7f); path.lineTo(cx - r * 0.25f, cy); path.close()
                drawPath(path, color = accent)
            }
            NearbyMatchSymbol.PEAK -> {
                path.moveTo(cx - r, cy + r * 0.7f); path.lineTo(cx, cy - r * 0.75f); path.lineTo(cx + r, cy + r * 0.7f); path.close()
                drawPath(path, color = color.copy(alpha = 0.25f))
                drawPath(path, color = color, style = Stroke(width = 2.5f))
            }
            NearbyMatchSymbol.STAR -> {
                path.moveTo(cx, cy - r); path.lineTo(cx + r * 0.25f, cy - r * 0.25f); path.lineTo(cx + r, cy)
                path.lineTo(cx + r * 0.25f, cy + r * 0.25f); path.lineTo(cx, cy + r)
                path.lineTo(cx - r * 0.25f, cy + r * 0.25f); path.lineTo(cx - r, cy); path.lineTo(cx - r * 0.25f, cy - r * 0.25f); path.close()
                drawPath(path, color = color)
            }
            NearbyMatchSymbol.WAVE -> {
                path.moveTo(cx - r, cy + r * 0.1f)
                path.cubicTo(cx - r * 0.4f, cy - r * 0.7f, cx + r * 0.2f, cy + r * 0.8f, cx + r, cy - r * 0.1f)
                drawPath(path, color = color, style = Stroke(width = 2.5f))
            }
            NearbyMatchSymbol.PINE -> {
                path.moveTo(cx, cy - r * 0.85f); path.lineTo(cx + r * 0.72f, cy + r * 0.55f); path.lineTo(cx - r * 0.72f, cy + r * 0.55f); path.close()
                drawPath(path, color = accent.copy(alpha = 0.25f))
                drawPath(path, color = accent, style = Stroke(width = 2.5f))
            }
            NearbyMatchSymbol.LANTERN -> {
                drawCircle(color = TripventorySemanticColors.warning, radius = r * 0.65f, center = Offset(cx, cy), style = Stroke(width = 2.5f))
                drawCircle(color = TripventorySemanticColors.warning.copy(alpha = 0.35f), radius = r * 0.32f, center = Offset(cx, cy))
            }
            NearbyMatchSymbol.CRANE -> {
                path.moveTo(cx - r, cy); path.lineTo(cx, cy - r * 0.75f); path.lineTo(cx + r, cy - r * 0.2f); path.lineTo(cx, cy + r * 0.65f); path.close()
                drawPath(path, color = color.copy(alpha = 0.22f))
                drawPath(path, color = color, style = Stroke(width = 2.5f))
            }
        }
    }
}

/** Subtle pulse shown ONLY while real platform BLE scanning/advertising is active and reduced motion is off. */
@Composable
private fun ActiveDiscoveryRing(active: Boolean) {
    if (!active) return
    val reduced = remember { platformPrefersReducedMotion() }
    val scale = if (reduced) {
        0.7f
    } else {
        val transition = rememberInfiniteTransition(label = "nearby-pulse")
        val anim by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
            label = "ring-radius",
        )
        anim
    }
    val tint = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(28.dp)) {
        drawCircle(tint.copy(alpha = 0.28f), radius = size.minDimension * 0.45f * scale)
        drawCircle(tint, radius = size.minDimension * 0.16f)
    }
}

@Composable
internal fun NearbyHostBadgeCard(
    nearby: NearbySessionStateDto,
    strings: UiStrings,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var radioStatus by remember(nearby.discoveryTokenHex) { mutableStateOf(NearbyRadioStatus.IDLE) }
    val supported = remember { flightNearbySupported() }
    val bgSignal by FlightNearbyLifecycleBridge.backgroundSignal.collectAsState()
    val initialBg = remember { bgSignal }
    LaunchedEffect(bgSignal) {
        if (bgSignal != initialBg) {
            stopFlightNearbyAdvertising()
            onStop()
        }
    }
    DisposableEffect(nearby.discoveryTokenHex, nearby.active) {
        val token = nearby.discoveryTokenHex
        val sym = nearby.symbolKey
        val num = nearby.matchNumber
        if (supported && nearby.active && !token.isNullOrBlank() && !sym.isNullOrBlank() && !num.isNullOrBlank()) {
            startFlightNearbyAdvertising(token, sym, num) { radioStatus = it }
        } else {
            radioStatus = NearbyRadioStatus.UNSUPPORTED
        }
        onDispose { stopFlightNearbyAdvertising() }
    }
    val symbol = NearbyMatchSymbol.byKey(nearby.symbolKey)
    Surface(
        modifier = modifier.fillMaxWidth().testTag("fly-nearby-host-card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NearbySymbolGlyph(nearby.symbolKey)
                Column(Modifier.weight(1f)) {
                    Text(
                        strings.text(UiTextFlyTogether.NEARBY_MATCH_LABEL, symbol.label(strings.language.code), nearby.matchNumber.orEmpty()),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when (radioStatus) {
                            NearbyRadioStatus.ACTIVE -> strings.text(UiTextFlyTogether.NEARBY_HOST_HINT)
                            NearbyRadioStatus.BLUETOOTH_OFF -> strings.text(UiTextFlyTogether.NEARBY_BLUETOOTH_OFF)
                            NearbyRadioStatus.PERMISSION_DENIED -> strings.text(UiTextFlyTogether.NEARBY_PERMISSION)
                            else -> strings.text(UiTextFlyTogether.NEARBY_UNSUPPORTED)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ActiveDiscoveryRing(active = radioStatus == NearbyRadioStatus.ACTIVE)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (radioStatus == NearbyRadioStatus.IDLE || radioStatus == NearbyRadioStatus.FAILED) {
                    OutlinedButton(onClick = onRestart, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(strings.text(UiTextFlyTogether.NEARBY_RESTART))
                    }
                }
                TextButton(
                    onClick = {
                        stopFlightNearbyAdvertising()
                        onStop()
                    },
                    modifier = Modifier.heightIn(min = 44.dp).testTag("fly-nearby-stop"),
                ) {
                    Text(strings.text(UiTextFlyTogether.NEARBY_STOP))
                }
            }
        }
    }
}

/** Combined Join-by-Code and optional foreground Nearby panel — never fakes discovery or leaks tokenHex. */
@Composable
internal fun JoinByCodeAndNearbyPanel(
    api: FlightShareApi,
    strings: UiStrings,
    onDone: () -> Unit,
    onJoinedOrPending: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var radioStatus by remember { mutableStateOf(NearbyRadioStatus.IDLE) }
    val hosts = remember { mutableStateListOf<DiscoveredNearbyHost>() }
    val supported = remember { flightNearbySupported() }

    LaunchedEffect(supported) {
        if (supported) {
            startFlightNearbyScanning(
                onHostFound = { host ->
                    if (hosts.none { it.tokenHex == host.tokenHex }) hosts.add(host)
                },
                onStatus = { radioStatus = it },
            )
        } else {
            radioStatus = NearbyRadioStatus.UNSUPPORTED
        }
    }
    DisposableEffect(Unit) {
        onDispose { stopFlightNearbyScanning() }
    }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("fly-join-code-panel"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    strings.text(
                        when {
                            radioStatus == NearbyRadioStatus.ACTIVE -> UiTextFlyTogether.NEARBY_JOIN_TITLE
                            !supported -> UiTextFlyTogether.CODE_ENTRY_TITLE
                            else -> UiTextFlyTogether.INBOX_JOIN_BY_CODE
                        },
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                ActiveDiscoveryRing(active = radioStatus == NearbyRadioStatus.ACTIVE)
            }
            Text(
                when {
                    !supported -> strings.text(UiTextFlyTogether.CODE_ENTRY_SUBTITLE)
                    radioStatus == NearbyRadioStatus.ACTIVE -> strings.text(UiTextFlyTogether.NEARBY_JOIN_HINT)
                    radioStatus == NearbyRadioStatus.BLUETOOTH_OFF -> strings.text(UiTextFlyTogether.NEARBY_BLUETOOTH_OFF)
                    radioStatus == NearbyRadioStatus.PERMISSION_DENIED -> strings.text(UiTextFlyTogether.NEARBY_PERMISSION)
                    else -> strings.text(UiTextFlyTogether.NEARBY_UNSUPPORTED)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Identical symbol + localized phrase + match number on both phones (NEVER shows tokenHex).
            hosts.forEach { host ->
                val symbol = NearbyMatchSymbol.byKey(host.symbolKey)
                val badgeText = strings.text(UiTextFlyTogether.NEARBY_MATCH_LABEL, symbol.label(strings.language.code), host.matchNumber)
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val result = runShareCall { api.joinRequest(JoinByCodeRequestDto(nearbyTokenHex = host.tokenHex)) }
                            result.onSuccess { res ->
                                when (res.status) {
                                    "PENDING_APPROVAL" -> { isError = false; feedback = strings.text(UiTextFlyTogether.CODE_PENDING_APPROVAL); onJoinedOrPending() }
                                    "INVITATION_READY" -> { isError = false; onJoinedOrPending(); onDone() }
                                    else -> { isError = true; feedback = strings.text(UiTextFlyTogether.CODE_INVALID) }
                                }
                            }.onFailure {
                                isError = true
                                feedback = strings.text(UiTextFlyTogether.ACTION_FAILED)
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("fly-nearby-host-${host.symbolKey}-${host.matchNumber}"),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        NearbySymbolGlyph(host.symbolKey, Modifier.size(26.dp))
                        Text(badgeText, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            OutlinedTextField(
                value = code,
                onValueChange = { raw ->
                    code = raw.trim().uppercase().filter { it.isLetterOrDigit() || it == '-' }.take(10)
                },
                label = { Text(strings.text(UiTextFlyTogether.CODE_ENTRY_HINT)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("fly-code-input"),
            )
            feedback?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.testTag("fly-code-feedback"),
                )
            }
            val cleanedCode = code.replace("-", "").replace(" ", "")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDone, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(strings.text(UiTextFlyTogether.CLOSE))
                }
                Button(
                    enabled = !busy && cleanedCode.length >= 6,
                    onClick = {
                        busy = true
                        scope.launch {
                            val result = runShareCall { api.joinRequest(JoinByCodeRequestDto(shortCode = cleanedCode)) }
                            result.onSuccess { res ->
                                when (res.status) {
                                    "PENDING_APPROVAL" -> { isError = false; onJoinedOrPending(); feedback = strings.text(UiTextFlyTogether.CODE_PENDING_APPROVAL) }
                                    "INVITATION_READY" -> { isError = false; onJoinedOrPending(); onDone() }
                                    "RATE_LIMITED" -> { isError = true; feedback = strings.text(UiTextFlyTogether.CODE_RATE_LIMITED) }
                                    else -> { isError = true; feedback = strings.text(UiTextFlyTogether.CODE_INVALID) }
                                }
                            }.onFailure {
                                isError = true
                                feedback = strings.text(UiTextFlyTogether.ACTION_FAILED)
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-code-submit"),
                ) { Text(strings.text(UiTextFlyTogether.CODE_ENTRY_ACTION)) }
            }
        }
    }
}
