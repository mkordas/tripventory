package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.api.AirportBoardFlightResponse
import io.tripventory.geography.api.AirportFlightBoardResponse
import io.tripventory.geography.application.AirportDelayIndexCalculator
import io.tripventory.geography.application.AirportFlightBoardProvider
import io.tripventory.geography.domain.Airport
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** FIDS is optional. Missing provider data is not represented as an on-time flight board. */
class AeroDataBoxAirportFlightBoardProvider(
    private val client: AeroDataBoxClient,
    private val clock: Clock = Clock.systemUTC()
) : AirportFlightBoardProvider {
    override fun load(airport: Airport): AirportFlightBoardResponse? {
        val code = airport.icaoCode ?: airport.iataCode ?: return null
        val codeType = if (airport.icaoCode != null) "icao" else "iata"
        val zone = airport.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: return null
        val nowInstant = clock.instant()
        val now = LocalDateTime.ofInstant(nowInstant, zone)
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
        val from = now.minusHours(2).format(formatter)
        val to = now.plusHours(10).format(formatter)
        val response = try {
            client.get(AeroDataBoxClient.Operation.BOARD, validate = {
                it == null || (it.path("departures").isArray && it.path("arrivals").isArray)
            }) { builder ->
                builder.path("/flights/airports/{codeType}/{code}/{from}/{to}")
                    .queryParam("direction", "Both")
                    .queryParam("withLeg", true)
                    .queryParam("withCancelled", true)
                    .queryParam("withCodeshared", true)
                    .queryParam("withCargo", false)
                    .queryParam("withPrivate", false)
                    .build(codeType, code, from, to)
            }
        } catch (_: ServiceUnavailableException) {
            return null
        }
        val departures = mapFlights(response, "Departure")
        val arrivals = mapFlights(response, "Arrival")
        return AirportFlightBoardResponse(
            sourceCode = "AERODATABOX",
            refreshedAt = nowInstant,
            departures = departures,
            arrivals = arrivals,
            delayIndex = AirportDelayIndexCalculator.calculate(departures + arrivals)
        )
    }

    private fun mapFlights(response: JsonNode?, direction: String): List<AirportBoardFlightResponse> {
        if (response == null) return emptyList()
        val key = if (direction == "Departure") "departures" else "arrivals"
        val items = response.path(key).takeIf { it.isArray }
            ?: response.path("items").takeIf { it.isArray }
            ?: return emptyList()
        return (0 until items.size()).mapNotNull { index ->
            val item = items.get(index)
            val airportSide = if (direction == "Departure") item.path("departure") else item.path("arrival")
            val otherSide = if (direction == "Departure") item.path("arrival") else item.path("departure")
            val scheduled = airportSide.path("scheduledTime").textOrNull("local")
            val estimated = airportSide.path("revisedTime").textOrNull("local")
                ?: airportSide.path("estimatedTime").textOrNull("local")
            val number = item.textOrNull("number") ?: item.textOrNull("flightNumber") ?: return@mapNotNull null
            val codeshareStatus = item.textOrNull("codeshareStatus")
            val isCodeshare = codeshareStatus?.equals("IsCodeshared", ignoreCase = true) == true
            AirportBoardFlightResponse(
                flightNumber = number,
                airlineName = item.path("airline").textOrNull("name"),
                direction = direction.uppercase(),
                otherAirportCode = otherSide.path("airport").textOrNull("iata")
                    ?: otherSide.path("airport").textOrNull("icao"),
                otherAirportName = otherSide.path("airport").textOrNull("name"),
                scheduledTimeLocal = scheduled,
                estimatedTimeLocal = estimated,
                terminal = airportSide.textOrNull("terminal"),
                gate = airportSide.textOrNull("gate"),
                status = item.textOrNull("status"),
                delayMinutes = AirportDelayIndexCalculator.delayMinutes(scheduled, estimated),
                isCodeshare = isCodeshare,
                scheduledDepartureUtc = item.path("departure").path("scheduledTime").textOrNull("utc")
                    ?: item.path("departure").path("scheduledTime").textOrNull("local")?.let {
                        runCatching { java.time.OffsetDateTime.parse(it.replace(' ', 'T')).toInstant().toString() }.getOrNull()
                    },
                departureLocal = item.path("departure").path("scheduledTime").textOrNull("local"),
                arrivalLocal = item.path("arrival").path("scheduledTime").textOrNull("local")
            )
        }
    }

    private fun JsonNode.textOrNull(field: String): String? =
        path(field).takeIf { !it.isMissingNode && !it.isNull && it.isValueNode }?.asString()?.takeIf(String::isNotBlank)
}
