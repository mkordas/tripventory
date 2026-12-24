package io.tripventory.shared.flight.preview

import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlinx.datetime.Instant

enum class PreviewPathKind { GREAT_CIRCLE, FILED }

data class PreviewAirport(
    val iataCode: String,
    val point: GeoPoint,
)

data class PreviewPathPart(val points: List<GeoPoint>) {
    init {
        require(points.size >= 2) { "A preview path part needs at least two points" }
        require(points.all(GeoPoint::isValid)) { "Preview path points must be valid WGS-84 coordinates" }
    }
}

data class PreviewUtcBounds(
    val departureUtc: Instant,
    val arrivalUtc: Instant,
) {
    init {
        require(arrivalUtc > departureUtc) { "Preview arrival must be after departure" }
    }
}

data class PreviewRunwayEndSelection(
    val originRunwayEnd: String? = null,
    val destinationRunwayEnd: String? = null,
)

data class PreviewInput(
    val flightId: String,
    val origin: PreviewAirport,
    val destination: PreviewAirport,
    val geometry: List<PreviewPathPart>,
    val pathKind: PreviewPathKind,
    val utcBounds: PreviewUtcBounds? = null,
    val selectedRunwayEnds: PreviewRunwayEndSelection? = null,
) {
    companion object {
        fun from(journey: FlightJourneyDto): PreviewInputResult {
            if (journey.status.isCancelled()) return PreviewInputResult.Cancelled

            val origin = journey.origin?.toPreviewAirport()
            val destination = journey.effectiveDestination()?.toPreviewAirport()
            return ready(
                flightId = journey.flightId,
                origin = origin,
                destination = destination,
                utcBounds = revisedOrScheduledBounds(journey),
            )
        }

        fun from(
            flight: FlightActivityDto,
            origin: GeoPoint?,
            destination: GeoPoint?,
        ): PreviewInputResult = fromCachedFlight(
            flightId = flight.id,
            status = flight.status,
            originIata = flight.flight.originIata,
            destinationIata = flight.flight.destinationIata,
            actualDestinationIata = flight.actualDestinationIata,
            origin = origin,
            destination = destination,
            departureUtc = flight.flight.scheduledDeparture.instantUtc,
            arrivalUtc = flight.flight.scheduledArrival.instantUtc,
        )

        fun from(
            flight: DateOnlyFlightDto,
            origin: GeoPoint?,
            destination: GeoPoint?,
        ): PreviewInputResult = fromCachedFlight(
            flightId = flight.id,
            status = flight.status,
            originIata = flight.originIata,
            destinationIata = flight.destinationIata,
            actualDestinationIata = flight.actualDestinationIata,
            origin = origin,
            destination = destination,
            departureUtc = null,
            arrivalUtc = null,
        )

        private fun fromCachedFlight(
            flightId: String,
            status: String,
            originIata: String,
            destinationIata: String,
            actualDestinationIata: String?,
            origin: GeoPoint?,
            destination: GeoPoint?,
            departureUtc: String?,
            arrivalUtc: String?,
        ): PreviewInputResult {
            if (status.isCancelled()) return PreviewInputResult.Cancelled

            val originCode = originIata.trim().uppercase()
            val destinationCode = effectiveDestinationIata(status, destinationIata, actualDestinationIata)
                .trim()
                .uppercase()
            if (originCode.isBlank() || destinationCode.isBlank() || origin == null || destination == null) {
                return PreviewInputResult.MissingEndpoint
            }
            if (originCode == destinationCode) return PreviewInputResult.SameAirport
            if (!origin.isValid || !destination.isValid || origin.sameLocation(destination)) {
                return PreviewInputResult.InvalidCoordinates
            }

            return PreviewInputResult.Ready(
                PreviewInput(
                    flightId = flightId,
                    origin = PreviewAirport(originCode, origin),
                    destination = PreviewAirport(destinationCode, destination),
                    geometry = listOf(PreviewPathPart(listOf(origin, destination))),
                    pathKind = PreviewPathKind.GREAT_CIRCLE,
                    utcBounds = instantBounds(departureUtc, arrivalUtc),
                )
            )
        }

        private fun ready(
            flightId: String,
            origin: PreviewAirport?,
            destination: PreviewAirport?,
            utcBounds: PreviewUtcBounds?,
        ): PreviewInputResult {
            if (origin == null || destination == null) return PreviewInputResult.MissingEndpoint
            if (origin.iataCode.isBlank() || destination.iataCode.isBlank()) return PreviewInputResult.MissingEndpoint
            if (origin.iataCode == destination.iataCode) return PreviewInputResult.SameAirport
            if (!origin.point.isValid || !destination.point.isValid || origin.point.sameLocation(destination.point)) {
                return PreviewInputResult.InvalidCoordinates
            }

            return PreviewInputResult.Ready(
                PreviewInput(
                    flightId = flightId,
                    origin = origin,
                    destination = destination,
                    geometry = listOf(PreviewPathPart(listOf(origin.point, destination.point))),
                    pathKind = PreviewPathKind.GREAT_CIRCLE,
                    utcBounds = utcBounds,
                )
            )
        }

        private fun revisedOrScheduledBounds(journey: FlightJourneyDto): PreviewUtcBounds? {
            if (journey.revisedDepartureUtc != null && journey.revisedArrivalUtc != null) {
                return instantBounds(journey.revisedDepartureUtc, journey.revisedArrivalUtc)
            }
            return instantBounds(journey.scheduledDepartureUtc, journey.scheduledArrivalUtc)
        }

        private fun instantBounds(departureUtc: String?, arrivalUtc: String?): PreviewUtcBounds? {
            if (departureUtc == null || arrivalUtc == null) return null
            val departure = runCatching { Instant.parse(departureUtc) }.getOrNull() ?: return null
            val arrival = runCatching { Instant.parse(arrivalUtc) }.getOrNull() ?: return null
            if (arrival <= departure) return null
            return PreviewUtcBounds(departure, arrival)
        }

        private fun FlightJourneyAirportDto.toPreviewAirport(): PreviewAirport =
            PreviewAirport(iataCode.trim().uppercase(), GeoPoint(latitude, longitude))

        private fun FlightJourneyDto.effectiveDestination(): FlightJourneyAirportDto? =
            if (status == "DIVERTED") actualDestination ?: destination else destination

        private fun effectiveDestinationIata(
            status: String,
            destinationIata: String,
            actualDestinationIata: String?,
        ): String = if (status == "DIVERTED") actualDestinationIata ?: destinationIata else destinationIata

        // Distinct airport codes may resolve to the same point; this is unusable route geometry,
        // not proof that the airport identities are the same. Normalize the antimeridian and poles.
        private fun GeoPoint.sameLocation(other: GeoPoint): Boolean =
            lat == other.lat && (lat == 90.0 || lat == -90.0 ||
                Geodesic.normalizeLonHalfOpen(lon) == Geodesic.normalizeLonHalfOpen(other.lon))

        private fun String.isCancelled(): Boolean = trim().uppercase() == "CANCELLED"
    }
}

sealed interface PreviewInputResult {
    data class Ready(val input: PreviewInput) : PreviewInputResult
    data object MissingEndpoint : PreviewInputResult
    data object SameAirport : PreviewInputResult
    data object Cancelled : PreviewInputResult
    data object InvalidCoordinates : PreviewInputResult
}
