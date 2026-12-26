package io.tripventory.aviation.api

import io.tripventory.aviation.application.CountryFlightReasons
import io.tripventory.aviation.application.FlightCountryImpact
import io.tripventory.aviation.application.FlightCountryImpactService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightPotential
import io.tripventory.aviation.application.FlightPotentialBriefingValue
import io.tripventory.aviation.application.FlightPotentialAirport
import io.tripventory.aviation.application.FlightPotentialCountry
import io.tripventory.aviation.application.FlightPotentialService
import io.tripventory.aviation.application.FlightPotentialSetProgress
import io.tripventory.aviation.application.FlightPotentialTrophyTier
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.FlightLanding
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.FlightPotentialAirportDto
import io.tripventory.shared.api.FlightPotentialBriefingDto
import io.tripventory.shared.api.FlightPotentialBriefingValueDto
import io.tripventory.shared.api.FlightPotentialCountryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightPotentialSetProgressDto
import io.tripventory.shared.api.FlightPotentialTrophyTierDto
import io.tripventory.shared.api.FlightPotentialVariantDto
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** TV-101: country-counting explanations/preview, per-landing override, booking code and flight removal. */
@RestController
class FlightExtrasController(
    private val impact: FlightCountryImpactService,
    private val extras: FlightExtrasService,
    private val potential: FlightPotentialService,
    private val currentUser: CurrentUserProvider,
    private val airportSnapshot: AirportSnapshotService
) {
    @GetMapping("/api/v1/countries/flight-reasons")
    fun reasons(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?): List<CountryFlightReasons> =
        impact.reasons(currentUser.requireUserId(), acceptLanguage)

    /** Dry run: what adding this flight would add to or remove from the visited countries. Persists nothing. */
    @PostMapping("/api/v1/flights/country-impact")
    fun preview(
        @Valid @RequestBody request: ManualFlightRequest,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): FlightCountryImpact = impact.preview(currentUser.requireUserId(), request.toCommand(), acceptLanguage)

    /** How this flight's landing is treated for country counting; 404 until the flight has landed. */
    @GetMapping("/api/v1/flights/{flightId}/country-stay")
    fun landing(@PathVariable flightId: UUID): FlightLanding =
        impact.landing(currentUser.requireUserId(), flightId) ?: throw NotFoundException("This flight has no counted landing yet")

    @GetMapping("/api/v1/flights/{flightId}/booking")
    fun booking(@PathVariable flightId: UUID) = BookingResponse(extras.bookingCode(currentUser.requireUserId(), flightId))

    /** Private, non-cacheable read-only scenario for one saved planned flight; nothing is written. */
    @GetMapping("/api/v1/flights/{flightId}/potential")
    fun potential(@PathVariable flightId: UUID): ResponseEntity<FlightPotentialDto> =
        potentialResponse(potential.evaluate(currentUser.requireUserId(), flightId), single = true)

    @PostMapping("/api/v1/flights/potential")
    fun selection(@Valid @RequestBody request: FlightPotentialRequest): ResponseEntity<FlightPotentialDto> {
        val owner = currentUser.requireUserId()
        val ids = request.flightIds.map { requireNotNull(it) { "Missing flight ID" } }
        val result = potential.evaluateSelection(owner, ids, request.expectedVersions)
        return potentialResponse(result, single = ids.distinct().size == 1)
    }

    private fun potentialResponse(result: FlightPotential, single: Boolean): ResponseEntity<FlightPotentialDto> {
        val touched = result.variants.flatMap { it.airports }.map { UUID.fromString(it.airportId) }.toSet()
        val airports = if (touched.isEmpty()) emptyMap() else
            airportSnapshot.airportsByIds(touched).associateBy { it.geoEntityId.toString() }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(result.toDto(airports, single))
    }

    @PutMapping("/api/v1/flights/{flightId}/booking")
    fun setBooking(@PathVariable flightId: UUID, @Valid @RequestBody request: BookingRequest) =
        BookingResponse(extras.setBookingCode(currentUser.requireUserId(), flightId, request.bookingCode))

    /** COUNT forces the landing country to count, TRANSIT forces it not to, AUTO restores the transit-limit rule. */
    @PutMapping("/api/v1/flights/{flightId}/country-stay")
    fun setStay(@PathVariable flightId: UUID, @Valid @RequestBody request: StayOverrideRequest) =
        StayOverrideResponse(extras.setStayOverride(currentUser.requireUserId(), flightId, request.mode))

    @DeleteMapping("/api/v1/flights/{flightId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable flightId: UUID) = extras.remove(currentUser.requireUserId(), flightId)
}

data class FlightPotentialRequest(
    @field:Size(min = 1, max = FlightPotentialService.MAX_SELECTED_PLANS) val flightIds: List<UUID?>,
    @field:Size(max = FlightPotentialService.MAX_SELECTED_PLANS) val expectedVersions: Map<UUID, Long>? = null,
)

data class BookingRequest(@field:Size(max = 16) val bookingCode: String? = null)
data class BookingResponse(val bookingCode: String?)
data class StayOverrideRequest(@field:Size(min = 4, max = 12) val mode: String)
data class StayOverrideResponse(val overrideMode: String?)

private fun FlightPotential.toDto(airports: Map<String, Airport>, single: Boolean) = FlightPotentialDto(
    flightId = flightId.toString(),
    version = version,
    variants = variants.map { variant ->
        FlightPotentialVariantDto(
            assumption = variant.assumption.name,
            countries = variant.countries.map { it.toDto() },
            airports = variant.airports.map { it.toDto(airports[it.airportId]) },
            setProgress = variant.setProgress.map { it.toDto() },
            trophyTiers = variant.trophyTiers.map { it.toDto() },
            truncated = variant.truncated,
        )
    },
    // The existing ID/version identify the first requested leg. A route briefing is only meaningful for one.
    briefing = if (!single) null else FlightPotentialBriefingDto(
        loadedAt = briefing.loadedAt.toString(),
        distanceKilometers = briefing.distanceKilometers.toDto(),
        distanceEarthSharePercent = briefing.distanceEarthSharePercent.toDto(),
        scheduledDurationMinutes = briefing.scheduledDurationMinutes.toDto(),
        clockChangeMinutes = briefing.clockChangeMinutes.toDto(),
        crossesEquator = briefing.crossesEquator.toDto(),
        crossesDateLine = briefing.crossesDateLine.toDto(),
        destinationRarityTier = briefing.destinationRarityTier.toDto(),
        destinationAnnualPassengers = briefing.destinationAnnualPassengers.toDto(),
        destinationSpecialApproach = briefing.destinationSpecialApproach.toDto(),
        firstAircraftType = briefing.firstAircraftType.toDto(),
        firstCountry = briefing.firstCountry.toDto(),
        firstAirport = briefing.firstAirport.toDto(),
    ),
)

private fun <T> FlightPotentialBriefingValue<T>.toDto() =
    FlightPotentialBriefingValueDto(state = state.name, value = value)

private fun FlightPotentialCountry.toDto() = FlightPotentialCountryDto(countryId, beforeCounted, afterCounted)

private fun FlightPotentialAirport.toDto(airport: Airport?) =
    FlightPotentialAirportDto(
        airportId, beforeStates.map { it.name }, afterStates.map { it.name }, airport?.iataCode, airport?.name
    )

private fun FlightPotentialSetProgress.toDto() = FlightPotentialSetProgressDto(
    collectionId = collectionId.toString(),
    systemCode = systemCode,
    editionToken = editionToken,
    beforeCollected = beforeCollected,
    afterCollected = afterCollected,
    total = total,
    state = state.name,
)

private fun FlightPotentialTrophyTier.toDto() =
    FlightPotentialTrophyTierDto(familyId, tier, beforeUnlocked, afterUnlocked)
