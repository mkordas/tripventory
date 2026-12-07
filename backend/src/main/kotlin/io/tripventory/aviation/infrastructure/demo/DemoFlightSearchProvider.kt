package io.tripventory.aviation.infrastructure.demo

import io.tripventory.aviation.application.FlightSearchProvider
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Synthetic fixture only. It is not a schedule feed and must never be shown as live flight data. */
@Component
@Profile("local")
class DemoFlightSearchProvider : FlightSearchProvider {
    override val providerCode = "DEMO_FIXTURE"
    private val resolvedCandidates = ConcurrentHashMap<String, FlightCandidate>()

    override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> {
        if (criteria.originIata != "KRK" || criteria.destinationIata != "FRA" || criteria.departureDate.toString() != "2027-06-15") {
            return emptyList()
        }

        // The second fixture intentionally overlaps the first. It exists to test timeline
        // concurrency and validation; neither candidate is a real airline schedule.
        return listOf(
            candidate(
                candidateId = "demo:TV1001:2027-06-15",
                flightNumber = "TV1001",
                departureLocal = "2027-06-15T06:30:00",
                arrivalLocal = "2027-06-15T08:05:00"
            ),
            candidate(
                candidateId = "demo:TV1004:2027-06-15",
                flightNumber = "TV1004",
                departureLocal = "2027-06-15T07:00:00",
                arrivalLocal = "2027-06-15T08:35:00"
            )
        ).also { results -> results.forEach { resolvedCandidates[it.candidateId] = it } }
    }

    override fun searchByNumber(flightNumber: String, date: java.time.LocalDate): List<FlightCandidate> =
        search(FlightSearchCriteria("KRK", "FRA", date)).filter { it.flightNumber == flightNumber }

    override fun resolve(candidateId: String): FlightCandidate? = resolvedCandidates[candidateId]

    private fun candidate(candidateId: String, flightNumber: String, departureLocal: String, arrivalLocal: String) =
        FlightCandidate(
            providerCode = providerCode,
            candidateId = candidateId,
            flightNumber = flightNumber,
            marketingCarrierCode = "TV",
            operatingCarrierCode = "TV",
            originIata = "KRK",
            destinationIata = "FRA",
            scheduledDeparture = FlightTime.resolve(LocalDateTime.parse(departureLocal), ZoneId.of("Europe/Warsaw")),
            scheduledArrival = FlightTime.resolve(LocalDateTime.parse(arrivalLocal), ZoneId.of("Europe/Berlin")),
            aircraftTypeCode = "DEMO-AIRCRAFT",
            dataQualityLabel = "SYNTHETIC_DEMO_FIXTURE_NOT_REAL_SCHEDULE_DATA"
        )
}
