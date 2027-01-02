package io.tripventory.compose.overview.marginnote

import io.tripventory.compose.AirportDirectoryApi
import io.tripventory.compose.FlightApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.timeline.LogbookApi
import io.tripventory.shared.api.AirportContactPageDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.LostToTimeShelfDto
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.api.OnThisDayPageDto

/** One bounded private read per producer. Failures propagate so the selector can treat them as empty. */
internal interface MarginNoteReads {
    suspend fun onThisDay(date: String): OnThisDayPageDto
    suspend fun flightPotential(flightId: String): FlightPotentialDto?
    suspend fun marginalia(): MarginaliaSummaryDto?
    suspend fun lastMembers(): List<LastMemberDto>
    suspend fun airportContacts(): AirportContactPageDto
    suspend fun lostToTime(): LostToTimeShelfDto
}

internal class ApiMarginNoteReads(
    private val logbook: LogbookApi?,
    private val flights: FlightApi?,
    private val travel: TravelDataApi,
    private val airports: AirportDirectoryApi?,
) : MarginNoteReads {
    override suspend fun onThisDay(date: String): OnThisDayPageDto =
        logbook?.onThisDay(date) ?: OnThisDayPageDto(date)

    override suspend fun flightPotential(flightId: String): FlightPotentialDto? =
        flights?.flightPotential(flightId)

    override suspend fun marginalia(): MarginaliaSummaryDto? = travel.marginalia()

    override suspend fun lastMembers(): List<LastMemberDto> = travel.lastMembers()

    override suspend fun airportContacts(): AirportContactPageDto = travel.airportContacts(page = 0, size = 1)

    override suspend fun lostToTime(): LostToTimeShelfDto =
        airports?.lostToTime() ?: LostToTimeShelfDto()
}
