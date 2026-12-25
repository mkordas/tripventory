package io.tripventory.backend

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** The enplanement CHECK requires an https source; this one names the demo fixture and resolves nowhere. */
private const val LOCAL_DEMO_ENPLANEMENT_SOURCE = "https://example.invalid/tripventory-local-demo/enplanements"

/**
 * Fills the local profile with a large, synthetic travel history for manual testing: a world airport/city catalogue,
 * about 80 flights, country and city visits, and historical road trips. Opt-in (`tripventory.local.demo-data.enabled`),
 * local profile only. Everything goes through the normal application services, so every rule (overlaps, time zones,
 * provenance) applies; a row that would break a rule is logged and skipped. Re-running is safe: existing rows are reused.
 * Places are real public geography; the trips themselves are invented and describe nobody.
 */
@Component
@Profile("local")
@ConditionalOnProperty("tripventory.local.demo-data.enabled", havingValue = "true")
@Order(30)
class LocalDemoDataSeeder(
    private val jdbc: JdbcTemplate,
    private val flights: ManualFlightService,
    private val visits: VisitEpisodeService,
    private val roadTrips: RoadTripService,
    private val e2eSupport: LocalE2eSupportController,
    private val clock: Clock,
    @Value("\${tripventory.local.user-id}") private val userId: UUID,
    @Value("\${tripventory.local.demo-data.reset:false}") private val reset: Boolean,
    @Value("\${tripventory.local.demo-data.preview:false}") private val preview: Boolean
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(LocalDemoDataSeeder::class.java)

    override fun run(args: ApplicationArguments) {
        val demoFlights = if (preview) LocalDemoData.previewFlights() else LocalDemoData.flights()
        val demoVisits = if (preview) LocalDemoData.previewVisits() else LocalDemoData.visits()
        val demoTrips = if (preview) LocalDemoData.previewRoadTrips() else LocalDemoData.roadTrips()
        if (reset) {
            e2eSupport.resetCurrentUserTravelData()
        } else {
            val existingFlights = jdbc.queryForObject(
                "SELECT count(*) FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.user_id = ? AND a.deleted_at IS NULL",
                Int::class.java, userId
            ) ?: 0
            val existingVisits = jdbc.queryForObject(
                "SELECT count(*) FROM visit_episode WHERE user_id = ?",
                Int::class.java, userId
            ) ?: 0
            val existingTrips = roadTrips.list(userId).size
            // Skip only when the full synthetic set is already present; a partial or older seed falls through to the idempotent top-up below.
            if (existingFlights >= demoFlights.size &&
                existingVisits >= demoVisits.size &&
                existingTrips >= demoTrips.size
            ) {
                seedPolishDemoCityNames(jdbc)
                seedExtraAirports()
                seedAircraftTypes(demoFlights)
                log.info("Local demo data ready: reused {} flights, {} visits, {} road trips", existingFlights, existingVisits, existingTrips)
                return
            }
        }
        val places = LocalDemoData.places()
        // Kraków is provided by LocalReferenceDataSeeder rather than demo-places.tsv.
        val cityIds = seedPlaces(if (preview) places + fixtureAirports.getValue("KRK") else places)
        seedPolishDemoCityNames(jdbc)
        seedExtraAirports()
        val flightCount = seedFlights(places, demoFlights)
        seedAircraftTypes(demoFlights)
        val visitCount = seedVisits(cityIds, demoVisits)
        val tripCount = seedRoadTrips(cityIds, demoTrips)
        log.info("Local demo data ready: {} places, {} flights, {} visits, {} road trips", places.size, flightCount, visitCount, tripCount)
    }

    /** A two-letter code is an ISO 3166-1 alpha-2 country; anything longer is the map key of a curated territory (SABA, TRANSNISTRIA). */
    private fun countryId(code: String): UUID? =
        jdbc.query(
            if (code.length == 2) "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ? LIMIT 1"
            else "SELECT geo_entity_id FROM territorial_unit_detail WHERE map_key = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, code
        ).firstOrNull()

    /** Inserts missing cities and airports; returns city id by name. Existing entities (including the three fixture cities) are reused. */
    private fun seedPlaces(places: List<DemoPlace>): Map<String, UUID> {
        val cityIds = mutableMapOf<String, UUID>()
        places.forEach { place ->
            val country = countryId(place.iso2) ?: run { log.warn("Demo place {} skipped: unknown country {}", place.city, place.iso2); return@forEach }
            val existing = jdbc.query(
                """SELECT e.id FROM geo_entity e JOIN geo_entity_relationship r ON r.child_geo_entity_id = e.id AND r.parent_geo_entity_id = ?
                    WHERE e.entity_type = 'CITY' AND e.canonical_name = ? LIMIT 1""",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, country, place.city
            ).firstOrNull()
            val cityId = existing ?: UUID.nameUUIDFromBytes("LOCAL_DEMO:CITY:${place.iso2}:${place.city}".toByteArray())
            if (existing == null) {
                jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?) ON CONFLICT (id) DO NOTHING", cityId, place.city)
                jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind) VALUES (?, 'CITY') ON CONFLICT (geo_entity_id) DO NOTHING", cityId)
                jdbc.update(
                    "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'LOCAL_DEMO') ON CONFLICT (id) DO NOTHING",
                    UUID.nameUUIDFromBytes("LOCAL_DEMO:CITY_POINT:$cityId".toByteArray()), cityId, place.longitude, place.latitude
                )
                jdbc.update(
                    "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'LOCAL_DEMO') ON CONFLICT DO NOTHING",
                    UUID.nameUUIDFromBytes("LOCAL_DEMO:$country:$cityId".toByteArray()), country, cityId
                )
            }
            cityIds[place.city] = cityId
            if (place.iata != null && place.icao != null && place.airportName != null) seedAirport(place, cityId, country)
        }
        return cityIds
    }

    /** Adds the other airports of demo cities (all of London's, for example); idempotent, so existing databases get them on the next start. */
    private fun seedExtraAirports() {
        // Heal earlier synthetic airport rows without overwriting an imported canonical airport or a city geometry.
        LocalDemoData.airportCoordinates().forEach { (iata, position) ->
            val demoId = UUID.nameUUIDFromBytes("LOCAL_DEMO:AIRPORT:$iata".toByteArray())
            jdbc.update(
                "UPDATE airport_detail SET latitude = ?, longitude = ? WHERE geo_entity_id = ? AND current_iata_code = ? AND (latitude IS DISTINCT FROM ? OR longitude IS DISTINCT FROM ?)",
                position.first, position.second, demoId, iata, position.first, position.second
            )
        }
        LocalDemoData.extraAirports().forEach { airport ->
            val country = countryId(airport.iso2) ?: return@forEach
            val place = DemoPlace(airport.city, airport.iso2, airport.latitude, airport.longitude, airport.iata, airport.icao, airport.name, airport.timeZone, airport.annualPassengers, airport.passengersYear)
            val cityId = jdbc.query(
                """SELECT e.id FROM geo_entity e JOIN geo_entity_relationship r ON r.child_geo_entity_id = e.id AND r.parent_geo_entity_id = ?
                    WHERE e.entity_type = 'CITY' AND e.canonical_name = ? LIMIT 1""",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, country, airport.city
            ).firstOrNull()
            // A city the demo does not have yet (Bydgoszcz) is created together with its airport.
            if (cityId == null) seedPlaces(listOf(place)) else seedAirport(place, cityId, country)
            if (!airport.scheduledService) jdbc.update("UPDATE airport_detail SET scheduled_service = FALSE WHERE current_iata_code = ?", airport.iata)
            // Boardings for a demo-only airport: only the demo's own row is written, never an imported canonical airport.
            val boardings = airport.annualEnplanements
            val boardingsYear = airport.enplanementsYear
            if (boardings != null && boardingsYear != null) {
                jdbc.update(
                    """UPDATE airport_detail SET annual_enplanements = ?, enplanements_year = ?, enplanements_source = ?
                       WHERE geo_entity_id = ? AND annual_enplanements IS NULL AND annual_passengers IS NULL""".trimIndent(),
                    boardings, boardingsYear, LOCAL_DEMO_ENPLANEMENT_SOURCE,
                    UUID.nameUUIDFromBytes("LOCAL_DEMO:AIRPORT:${airport.iata}".toByteArray())
                )
            }
        }
    }

    private fun seedAirport(place: DemoPlace, cityId: UUID, countryId: UUID) {
        val iata = place.iata!!
        val airportId = UUID.nameUUIDFromBytes("LOCAL_DEMO:AIRPORT:$iata".toByteArray())
        val taken = jdbc.queryForObject("SELECT count(*) FROM airport_detail WHERE current_iata_code = ?", Int::class.java, iata) ?: 0
        if (taken == 0) {
            val (latitude, longitude) = LocalDemoData.airportPosition(place)
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?) ON CONFLICT (id) DO NOTHING", airportId, place.airportName)
            jdbc.update(
                """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, city_geo_entity_id, country_geo_entity_id, latitude, longitude, timezone_id)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
                airportId, iata, place.icao, cityId, countryId, latitude, longitude, place.timeZone
            )
            jdbc.update("INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'IATA', ?, 'LOCAL_DEMO') ON CONFLICT (id) DO NOTHING", UUID.nameUUIDFromBytes("$airportId:IATA".toByteArray()), airportId, iata)
            jdbc.update("INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'ICAO', ?, 'LOCAL_DEMO') ON CONFLICT (id) DO NOTHING", UUID.nameUUIDFromBytes("$airportId:ICAO".toByteArray()), airportId, place.icao)
        }
        // The real passenger list is still empty, so the demo supplies rounded figures to make the "largest unvisited airports" page usable.
        if (place.annualPassengers != null && place.passengersYear != null) {
            jdbc.update(
                "UPDATE airport_detail SET annual_passengers = ?, passengers_year = ?, passengers_source = 'LOCAL_DEMO' WHERE current_iata_code = ? AND annual_passengers IS NULL",
                place.annualPassengers, place.passengersYear, iata
            )
        }
    }

    private fun demoFlightId(flight: DemoFlight): UUID =
        UUID.nameUUIDFromBytes("LOCAL_DEMO:FLIGHT:${flight.date}:${flight.origin}:${flight.destination}".toByteArray())

    // Only enrich the named local fixtures. Never replace a recorded type or touch a removed flight.
    private fun seedAircraftTypes(fixtures: List<DemoFlight>) {
        fixtures.forEach { flight ->
            val type = flight.aircraftType ?: return@forEach
            jdbc.update(
                """UPDATE flight_activity f SET aircraft_type_code = ?
                   WHERE f.user_id = ? AND f.provider_code = ? AND f.provider_candidate_id = ?
                     AND f.aircraft_type_code IS NULL AND f.flight_status = 'COMPLETED'
                     AND EXISTS (SELECT 1 FROM activity a WHERE a.id = f.activity_id AND a.deleted_at IS NULL)""",
                type, userId, ManualFlightService.PROVIDER_CODE, demoFlightId(flight).toString()
            )
        }
    }

    private fun seedFlights(places: List<DemoPlace>, demoFlights: List<DemoFlight>): Int {
        val byIata = places.filter { it.iata != null }.associateBy { it.iata!! } + fixtureAirports
        val today = LocalDate.now(clock)
        var created = 0
        demoFlights.forEach { flight ->
            val from = byIata[flight.origin]
            val to = byIata[flight.destination]
            if (from?.timeZone == null || to?.timeZone == null) { log.warn("Demo flight {} skipped: unknown airport", flight.flightNumber); return@forEach }
            val departure = flight.departureLocal(today)
            val departureInstant = departure.atZone(ZoneId.of(from.timeZone)).toInstant()
            val arrivalInstant = departureInstant.plus(Duration.ofMinutes(LocalDemoData.blockMinutes(from, to)))
            val arrival = arrivalInstant.atZone(ZoneId.of(to.timeZone)).toLocalDateTime()
            val status = if (arrivalInstant.isBefore(clock.instant())) FlightStatus.COMPLETED else FlightStatus.PLANNED
            try {
                val result = flights.create(
                    userId,
                    ManualFlightCommand(
                        demoFlightId(flight),
                        flight.flightNumber, flight.origin, flight.destination,
                        ManualFlightMoment(departure.toString().take(16)), ManualFlightMoment(arrival.toString().take(16)), status
                    )
                )
                if (result.created) created++
            } catch (error: Exception) {
                log.warn("Demo flight {} {}-{} on {} skipped: {}", flight.flightNumber, flight.origin, flight.destination, flight.date, error.message)
            }
        }
        return created
    }

    private fun seedVisits(cityIds: Map<String, UUID>, demoVisits: List<DemoVisit>): Int {
        // Marking countries by hand is a profile mode (off by default); the demo switches it on so both ways can be tried.
        jdbc.update(
            """INSERT INTO user_country_counting_options(user_id, allow_manual_country_marking) VALUES (?, TRUE)
               ON CONFLICT (user_id) DO UPDATE SET allow_manual_country_marking = TRUE, updated_at = now()""",
            userId
        )
        var created = 0
        demoVisits.forEach { visit ->
            val entity = if (visit.kind == 'C') countryId(visit.key) else cityIds[visit.key]
            if (entity == null) { log.warn("Demo visit {} skipped: unknown place", visit.key); return@forEach }
            try {
                visits.create(
                    userId,
                    CreateVisitCommand(entity, VisitDatePrecision.valueOf(visit.precision), visit.startsOn, visit.endsOn, null, null, visit.notes)
                )
                created++
            } catch (error: Exception) {
                log.warn("Demo visit {} skipped: {}", visit.key, error.message)
            }
        }
        return created
    }

    private fun seedRoadTrips(cityIds: Map<String, UUID>, demoTrips: List<DemoRoadTrip>): Int {
        val existingTitles = roadTrips.list(userId).map { it.startsOn to it.travelMode }.toSet()
        var created = 0
        demoTrips.forEach { trip ->
            val mode = TravelMode.valueOf(trip.travelMode)
            if ((trip.startsOn to mode.name) in existingTitles) return@forEach
            val stops = trip.cities.map { stop ->
                HistoricalCityStopInput(
                    cityIds[stop.city] ?: run { log.warn("Demo road trip skipped: unknown city {}", stop.city); return@forEach },
                    transit = stop.transit
                )
            }
            try {
                roadTrips.createHistorical(
                    userId, trip.title, trip.startsOn, trip.endsOn, stops, null, mode,
                    startTime = trip.startTime, endTime = trip.endTime, timeZoneId = trip.timeZone
                )
                created++
            } catch (error: Exception) {
                log.warn("Demo road trip {} skipped: {}", trip.startsOn, error.message)
            }
        }
        return created
    }

    /** Time zone and coordinates of the three airports the plain local fixture already provides. */
    private val fixtureAirports = mapOf(
        "KRK" to DemoPlace("Kraków", "PL", 50.0777, 19.7848, "KRK", "EPKK", null, "Europe/Warsaw", null, null),
        "FRA" to DemoPlace("Frankfurt", "DE", 50.0379, 8.5622, "FRA", "EDDF", null, "Europe/Berlin", null, null),
        "CDG" to DemoPlace("Paris", "FR", 49.0097, 2.5479, "CDG", "LFPG", null, "Europe/Paris", null, null)
    )
}
