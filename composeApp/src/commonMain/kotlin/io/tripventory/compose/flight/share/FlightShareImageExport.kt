package io.tripventory.compose.flight.share

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PaintingStyle
import io.tripventory.compose.encodePng
import io.tripventory.shared.api.ShareableFlightLegDto
import io.tripventory.shared.flight.share.FlightExportSpec
import io.tripventory.shared.flight.share.FlightShareCardModel

/**
 * Renders safe Landscape (1200×630) or Story (1080×1920) PNG cards from allowlisted facts only.
 * STRICT PRIVACY INVARIANT: never embeds booking codes, private QR codes, or active invitation links.
 */
internal fun renderSafeFlightExportPng(
    leg: ShareableFlightLegDto,
    spec: FlightExportSpec,
): ByteArray? {
    check(!spec.includesBookingCode && !spec.includesPrivateQr && !spec.includesInvitationLink)
    val bitmap = ImageBitmap(spec.widthPx, spec.heightPx)
    val canvas = Canvas(bitmap)
    val w = spec.widthPx.toFloat()
    val h = spec.heightPx.toFloat()

    // Background canvas matching Tripventory dark palette.
    canvas.drawRect(0f, 0f, w, h, Paint().apply { color = Color(0xFF101522) })

    // Card surface plate.
    val padX = w * 0.08f
    val padY = if (h > w) h * 0.24f else h * 0.14f
    canvas.drawRoundRect(
        left = padX,
        top = padY,
        right = w - padX,
        bottom = h - padY,
        radiusX = 36f,
        radiusY = 36f,
        paint = Paint().apply { color = Color(0xFF1C2535) },
    )
    canvas.drawRoundRect(
        left = padX,
        top = padY,
        right = w - padX,
        bottom = h - padY,
        radiusX = 36f,
        radiusY = 36f,
        paint = Paint().apply {
            color = Color(0xFF343D52)
            style = PaintingStyle.Stroke
            strokeWidth = 3f
        },
    )

    // Route arc across the center of the safe card.
    val midY = h * 0.52f
    val start = Offset(padX + w * 0.12f, midY)
    val end = Offset(w - padX - w * 0.12f, midY)
    val ctrl = Offset(w * 0.5f, midY - (h * 0.14f))
    val arcPath = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(ctrl.x, ctrl.y, end.x, end.y)
    }
    canvas.drawPath(
        arcPath,
        Paint().apply {
            color = Color(0xFF879CF3)
            style = PaintingStyle.Stroke
            strokeWidth = 5f
            strokeCap = StrokeCap.Round
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f))
        },
    )
    canvas.drawCircle(start, 10f, Paint().apply { color = Color(0xFF879CF3) })
    canvas.drawCircle(end, 10f, Paint().apply { color = Color(0xFF48B591) })

    // Centered minimal geometric aircraft silhouette.
    val apex = Offset(w * 0.5f, midY - (h * 0.07f))
    val plane = Path().apply {
        moveTo(apex.x + 18f, apex.y)
        lineTo(apex.x - 12f, apex.y - 12f)
        lineTo(apex.x - 6f, apex.y)
        lineTo(apex.x - 12f, apex.y + 12f)
        close()
    }
    canvas.drawPath(plane, Paint().apply { color = Color(0xFFE8EBF5) })

    return runCatching { encodePng(bitmap) }.getOrNull()
}

internal fun safeExportFileName(leg: ShareableFlightLegDto, spec: FlightExportSpec): String {
    val route = "${leg.originIata}-${leg.destinationIata}".lowercase()
    return "tripventory-$route-${spec.name}.png"
}

internal fun landscapeExportSpec(): FlightExportSpec = FlightShareCardModel.LANDSCAPE_EXPORT
internal fun storyExportSpec(): FlightExportSpec = FlightShareCardModel.STORY_EXPORT
