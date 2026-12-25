package io.tripventory.shared.flight.preview

import kotlinx.datetime.Instant
import kotlin.math.roundToLong

data class PreviewClockPosition(
    val distanceFraction: Double,
    val approximateUtc: Instant?,
)

object PreviewClock {
    fun at(
        bounds: PreviewUtcBounds?,
        distanceFraction: Double,
    ): PreviewClockPosition = at(
        departureUtc = bounds?.departureUtc,
        arrivalUtc = bounds?.arrivalUtc,
        distanceFraction = distanceFraction,
    )

    fun at(
        departureUtc: Instant?,
        arrivalUtc: Instant?,
        distanceFraction: Double,
    ): PreviewClockPosition {
        val fraction = distanceFraction.coerceIn(0.0, 1.0)
        if (departureUtc == null || arrivalUtc == null || arrivalUtc <= departureUtc) {
            return PreviewClockPosition(fraction, null)
        }

        val departureMs = departureUtc.toEpochMilliseconds()
        val arrivalMs = arrivalUtc.toEpochMilliseconds()
        val offset = ((arrivalMs - departureMs) * fraction).roundToLong()
        return PreviewClockPosition(
            distanceFraction = fraction,
            approximateUtc = Instant.fromEpochMilliseconds(departureMs + offset),
        )
    }
}
