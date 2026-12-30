package io.tripventory.backend

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.NotFoundException
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.LocalE2eFixtureAccounts
import io.tripventory.shared.api.FlightTrackPointDto
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Deterministic recorded-track contract fixture for local browser evidence only.
 * Coordinates are invented; this never imports or calls a tracking provider. Store the
 * actual archive schema so the production journey reader, ownership check and client
 * offline-pack path are exercised without enabling historical archive rights.
 */
@RestController
@Profile("local")
@ConditionalOnProperty("tripventory.local.recorded-track-fixture", havingValue = "true")
@RequestMapping("/__test")
class LocalRecordedTrackE2eSupportController(
    private val jdbc: JdbcTemplate,
    private val currentUser: CurrentUserProvider,
    private val flights: FlightActivityRepository,
    private val json: ObjectMapper,
) {
    @PostMapping("/recorded-flight-track/{flightId}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun seed(
        request: HttpServletRequest,
        @PathVariable flightId: UUID,
        @RequestParam missingAltitude: Boolean,
    ) {
        val owner = currentUser.requireUserId()
        val localWorker = UUID.fromString("11111111-1111-4111-8111-111111111111")
        if (request.remoteAddr !in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1") ||
            (owner != localWorker && owner !in LocalE2eFixtureAccounts.userIds)) {
            throw NotFoundException("Recorded-track fixture is unavailable")
        }
        flights.lockUserTimeline(owner)
        val flight = flights.findByIdForUser(owner, flightId)
            ?: throw NotFoundException("Recorded-track fixture flight not found")
        val candidate = flight.candidate
        val departure = candidate.scheduledDeparture.instant
        val date = departure.atZone(ZoneOffset.UTC).toLocalDate()
        val expectedDate = LocalDate.of(2025, 6, if (missingAltitude) 16 else 15)
        if (flight.status != FlightStatus.COMPLETED || candidate.flightNumber != "TV1128" ||
            candidate.originIata != "KRK" || candidate.destinationIata != "CDG" ||
            flight.actualDestinationIata != null || date != expectedDate ||
            candidate.scheduledArrival.instant.isBefore(departure.plusSeconds(107L * 60L))) {
            throw NotFoundException("Recorded-track fixture flight not found")
        }
        val leg = LiveFlightKey(candidate.flightNumber, date, candidate.originIata,
            candidate.destinationIata, departure).cacheKey() + "|"
        fun point(minutes: Long, lat: Double, lon: Double, altitude: Int? = null) =
            FlightTrackPointDto(departure.plusSeconds(minutes * 60).toString(), lat, lon,
                altitudeMeters = altitude.takeUnless { missingAltitude })
        // A 38-minute unobserved interruption before the Alpine segment and another
        // before landing. Only two adjacent central points have measured altitude.
        val points = listOf(
            point(0, 50.0777, 19.7848), point(7, 49.60, 18.70),
            point(45, 46.085, 7.90, 10_200), point(50, 46.085, 7.40, 10_200),
            point(57, 46.14, 6.60),
            point(100, 48.70, 3.20), point(107, 49.0097, 2.5479),
        )
        // Exact local test record, never overwrite even another fixture's existing archive.
        check(jdbc.update(
            """INSERT INTO flight_personal_track(flight_id,owner_id,leg,source,observations)
                VALUES (?,?,?,'WINGBITS',CAST(? AS jsonb))
                ON CONFLICT(flight_id) DO NOTHING""",
            flightId, owner, leg, json.writeValueAsString(points),
        ) == 1) { "Recorded-track fixture already exists" }
    }
}
