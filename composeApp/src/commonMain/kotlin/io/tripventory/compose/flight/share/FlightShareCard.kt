package io.tripventory.compose.flight.share

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.ConfirmedCompanionAvatarDto
import io.tripventory.shared.api.ShareableFlightLegDto
import io.tripventory.shared.api.SharedFlightStatusKind
import io.tripventory.shared.api.SharedFlightStatusSnapshotDto
import io.tripventory.shared.flight.share.FlightShareCardModel
import kotlinx.datetime.LocalDate
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal fun avatarColorForKey(key: String): Color = when (key) {
    "teal" -> Color(0xFF1E5F5C)
    "amber" -> Color(0xFF6B4D1E)
    "violet" -> Color(0xFF473775)
    "coral" -> Color(0xFF6E3538)
    "mint" -> Color(0xFF215241)
    else -> Color(0xFF2C4270)
}

@Composable
internal fun CompanionAvatarCircle(
    initials: String,
    colorKey: String,
    size: Dp = 36.dp,
    borderColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(avatarColorForKey(colorKey))
            .border(1.5.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initials.take(2).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFE8EBF5),
            maxLines = 1,
        )
    }
}

@Composable
internal fun ConfirmedCompanionAvatarStack(
    companions: List<ConfirmedCompanionAvatarDto>,
    strings: UiStrings,
    modifier: Modifier = Modifier,
    maxVisible: Int = 4,
) {
    if (companions.isEmpty()) return
    val stack = FlightShareCardModel.avatarStack(companions, maxVisible)
    Row(
        modifier = modifier.testTag("fly-companion-avatars"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val avatarSize = 28.dp
        val step = 18.dp
        val totalWidth = avatarSize + step * (stack.visible.size - 1 + if (stack.overflowCount > 0) 1 else 0)
        Box(Modifier.width(totalWidth).height(avatarSize)) {
            stack.visible.forEachIndexed { idx, person ->
                CompanionAvatarCircle(
                    initials = person.initials,
                    colorKey = person.avatarColorKey,
                    size = avatarSize,
                    modifier = Modifier.offset(x = step * idx),
                )
            }
            if (stack.overflowCount > 0) {
                Box(
                    Modifier
                        .offset(x = step * stack.visible.size)
                        .size(avatarSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainerLow, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "+${stack.overflowCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        Text(
            strings.text(UiTextFlyTogether.COMPANIONS_LABEL),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun FlightStatusBadge(
    kind: SharedFlightStatusKind,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    val (labelKey, fg, bg) = when (kind) {
        SharedFlightStatusKind.PERSONALLY_CONFIRMED -> Triple(UiTextFlyTogether.ARRIVAL_CONFIRMED, TripventorySemanticColors.onSuccessContainer, TripventorySemanticColors.successContainer)
        SharedFlightStatusKind.LANDED -> Triple(UiTextFlyTogether.STATUS_LANDED, TripventorySemanticColors.onSuccessContainer, TripventorySemanticColors.successContainer)
        SharedFlightStatusKind.DELAYED -> Triple(UiTextFlyTogether.STATUS_DELAYED, TripventorySemanticColors.onWarningContainer, TripventorySemanticColors.warningContainer)
        SharedFlightStatusKind.CANCELLED, SharedFlightStatusKind.DIVERTED -> Triple(
            if (kind == SharedFlightStatusKind.CANCELLED) UiTextFlyTogether.STATUS_CANCELLED else UiTextFlyTogether.STATUS_DIVERTED,
            MaterialTheme.colorScheme.onErrorContainer,
            MaterialTheme.colorScheme.errorContainer,
        )
        SharedFlightStatusKind.IN_FLIGHT -> Triple(UiTextFlyTogether.STATUS_IN_FLIGHT, MaterialTheme.colorScheme.onPrimaryContainer, MaterialTheme.colorScheme.primaryContainer)
        SharedFlightStatusKind.CONNECTION -> Triple(UiTextFlyTogether.STATUS_CONNECTION, MaterialTheme.colorScheme.onSecondaryContainer, MaterialTheme.colorScheme.secondaryContainer)
        SharedFlightStatusKind.STALE_OR_UNKNOWN -> Triple(UiTextFlyTogether.STATUS_STALE, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHighest)
        SharedFlightStatusKind.REVOKED_OR_EXPIRED -> Triple(UiTextFlyTogether.STATUS_UNAVAILABLE, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHighest)
        SharedFlightStatusKind.SCHEDULED -> Triple(UiTextFlyTogether.STATUS_SCHEDULED, MaterialTheme.colorScheme.onPrimaryContainer, MaterialTheme.colorScheme.primaryContainer)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = bg,
    ) {
        Text(
            strings.text(labelKey),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

/** Signature illustrative boarding-pass arc with oriented vector aircraft (never implies fake live coords). */
@Composable
internal fun IllustrativeRouteArc(
    originIata: String,
    destIata: String,
    progressFraction: Float = 0.5f,
    isLiveConfirmed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val completedColor = TripventorySemanticColors.success
    val planeColor = MaterialTheme.colorScheme.onSurface
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val a11y = "$originIata to $destIata"
    Canvas(
        modifier = modifier
            .height(38.dp)
            .semantics { contentDescription = a11y },
    ) {
        val w = size.width
        val h = size.height
        val start = Offset(6f, h * 0.74f)
        val end = Offset(w - 6f, h * 0.74f)
        val control = Offset(w * 0.5f, h * 0.08f)

        fun bezier(t: Float): Offset {
            val u = 1f - t
            return Offset(
                u * u * start.x + 2 * u * t * control.x + t * t * end.x,
                u * u * start.y + 2 * u * t * control.y + t * t * end.y,
            )
        }

        val fullPath = Path().apply {
            moveTo(start.x, start.y)
            quadraticTo(control.x, control.y, end.x, end.y)
        }
        drawPath(
            fullPath,
            color = if (isLiveConfirmed) trackColor else lineColor.copy(alpha = 0.65f),
            style = Stroke(
                width = 2.5f,
                cap = StrokeCap.Round,
                pathEffect = if (isLiveConfirmed) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            ),
        )
        if (isLiveConfirmed) {
            val done = Path().apply {
                moveTo(start.x, start.y)
                for (i in 1..20) {
                    val p = bezier(progressFraction * (i / 20f))
                    lineTo(p.x, p.y)
                }
            }
            drawPath(done, color = completedColor, style = Stroke(width = 3f, cap = StrokeCap.Round))
        }

        val pt = bezier(progressFraction.coerceIn(0.15f, 0.85f))
        val ahead = bezier((progressFraction + 0.04f).coerceIn(0.18f, 0.92f))
        val deg = (atan2(ahead.y - pt.y, ahead.x - pt.x) * 180.0 / kotlin.math.PI).toFloat()

        drawCircle(lineColor, radius = 4.5f, center = start)
        drawCircle(completedColor, radius = 4.5f, center = end)

        rotate(degrees = deg, pivot = pt) {
            val plane = Path().apply {
                moveTo(pt.x + 8f, pt.y)
                lineTo(pt.x - 5f, pt.y - 5.5f)
                lineTo(pt.x - 2f, pt.y)
                lineTo(pt.x - 5f, pt.y + 5.5f)
                close()
            }
            drawPath(plane, color = planeColor)
        }
    }
}

/**
 * Signature Tripventory boarding-pass flight card reused across Share preview,
 * Invitations, Guest web mirror, and Following views.
 */
internal fun computeDayOffsetLabel(depLocal: String?, arrLocal: String?): String? {
    val d1 = depLocal?.take(10)?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val d2 = arrLocal?.take(10)?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val diff = d2.toEpochDays() - d1.toEpochDays()
    return when {
        diff > 0 -> "+${diff}d"
        diff < 0 -> "${diff}d"
        else -> null
    }
}

@Composable
internal fun FlightSharePreviewCard(
    leg: ShareableFlightLegDto,
    strings: UiStrings,
    modifier: Modifier = Modifier,
    humanContext: String? = null,
    statusKind: SharedFlightStatusKind? = null,
    statusSnapshot: SharedFlightStatusSnapshotDto? = null,
    companions: List<ConfirmedCompanionAvatarDto> = emptyList(),
    footer: (@Composable () -> Unit)? = null,
) {
    val effectiveKind = statusKind ?: statusSnapshot?.kind
    val scheduledDepTime = leg.scheduledDepartureLocal?.substringAfter('T', "")?.take(5)?.ifBlank { "—" } ?: "—"
    val disrupted = effectiveKind == SharedFlightStatusKind.CANCELLED || effectiveKind == SharedFlightStatusKind.DIVERTED
    val arrival = when {
        disrupted -> null
        effectiveKind == SharedFlightStatusKind.LANDED -> statusSnapshot?.arrivalDisplayLocal
        else -> statusSnapshot?.arrivalDisplayLocal ?: leg.scheduledArrivalLocal
    }
    val arrTime = arrival?.substringAfter('T', "")?.take(5)?.ifBlank { "—" } ?: "—"
    val dayOffset = computeDayOffsetLabel(leg.scheduledDepartureLocal, arrival)
    val delayedRevised = if (statusSnapshot?.kind == SharedFlightStatusKind.DELAYED) {
        statusSnapshot.primaryTimeLocal?.substringAfter('T', "")?.take(5)?.takeIf { it.isNotBlank() }
    } else null
    val delayedOriginal = if (delayedRevised != null) {
        (statusSnapshot?.originalTimeLocal ?: leg.scheduledDepartureLocal)?.substringAfter('T', "")?.take(5)?.takeIf { it.isNotBlank() }
    } else null
    val gateTerminal = listOfNotNull(
        statusSnapshot?.terminal?.takeIf { it.isNotBlank() }?.let { "T$it" },
        statusSnapshot?.gate?.takeIf { it.isNotBlank() }?.let { "Gate $it" },
    ).joinToString(" · ")
    val dateLabel = formatLocalizedShortDate(leg.scheduledDepartureLocal.orEmpty(), strings.language.code).orEmpty()
    val meta = listOfNotNull(
        leg.flightNumber.takeIf { it.isNotBlank() },
        dateLabel.takeIf { it.isNotBlank() },
        gateTerminal.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    Card(
        modifier = modifier.fillMaxWidth().testTag("fly-preview-card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    humanContext ?: meta.ifBlank { "${leg.originIata} → ${leg.destinationIata}" },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (effectiveKind != null) {
                    Spacer(Modifier.width(8.dp))
                    FlightStatusBadge(effectiveKind, strings)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        leg.originIata,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        leg.originCity ?: leg.originIata,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!leg.dateOnly) {
                        if (delayedRevised != null && delayedOriginal != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    delayedRevised,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TripventorySemanticColors.warning,
                                )
                                Text(
                                    delayedOriginal,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                                )
                            }
                        } else {
                            Text(
                                scheduledDepTime,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                IllustrativeRouteArc(
                    originIata = leg.originIata,
                    destIata = leg.destinationIata,
                    isLiveConfirmed = statusSnapshot?.kind == SharedFlightStatusKind.IN_FLIGHT && !statusSnapshot.illustrativeProgress,
                    modifier = Modifier.weight(1.1f),
                )
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(
                        statusSnapshot?.actualDestinationIata ?: leg.destinationIata,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        textAlign = TextAlign.End,
                    )
                    Text(
                        statusSnapshot?.actualDestinationIata ?: leg.destinationCity ?: leg.destinationIata,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                    )
                    if (!leg.dateOnly) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                arrTime,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.End,
                            )
                            if (dayOffset != null) {
                                Text(
                                    dayOffset,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
            if (humanContext != null && meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (companions.isNotEmpty()) {
                ConfirmedCompanionAvatarStack(companions, strings)
            }
            footer?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                it()
            }
        }
    }
}
