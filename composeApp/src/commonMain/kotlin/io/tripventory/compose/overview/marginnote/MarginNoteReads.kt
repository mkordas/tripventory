package io.tripventory.compose.overview.marginnote

import io.tripventory.compose.AirportDirectoryApi
import io.tripventory.compose.FlightApi
import io.tripventory.compose.KtorAirportDirectoryApi
import io.tripventory.compose.timeline.KtorLogbookApi
import io.tripventory.compose.story.StoryScope
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.ApiCallException
import kotlin.coroutines.cancellation.CancellationException
import io.tripventory.compose.overview.requireMarginNoteCurrent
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
    suspend fun airportContacts(candidateId: String? = null): AirportContactPageDto
    suspend fun lostToTime(): LostToTimeShelfDto
}

internal class ApiMarginNoteReads(
    private val logbook: LogbookApi?,
    private val flights: FlightApi?,
    private val travel: TravelDataApi?,
    private val airports: AirportDirectoryApi?,
    private val current: () -> Boolean,
    private val loadMarginalia: suspend (TravelDataApi) -> MarginaliaSummaryDto?,
    private val loadOnThisDay: suspend (LogbookApi, String) -> OnThisDayPageDto,
) : MarginNoteReads {
    override suspend fun onThisDay(date: String): OnThisDayPageDto =
        guarded { logbook?.let { loadOnThisDay(it, date) } ?: OnThisDayPageDto(date) }

    override suspend fun flightPotential(flightId: String): FlightPotentialDto? =
        guarded { flights?.flightPotential(flightId) }

    override suspend fun marginalia(): MarginaliaSummaryDto? = guarded { travel?.let { loadMarginalia(it) } }

    override suspend fun lastMembers(): List<LastMemberDto> = guarded { travel?.lastMembers().orEmpty() }

    override suspend fun airportContacts(candidateId: String?): AirportContactPageDto = guarded {
        val api = travel ?: throw UnsupportedOperationException("Margin note transport unavailable")
        if (candidateId == null) api.airportContacts(page = 0, size = 1) else api.airportContact(candidateId)
    }

    override suspend fun lostToTime(): LostToTimeShelfDto =
        guarded { airports?.lostToTime() ?: LostToTimeShelfDto() }
    private suspend fun <T> guarded(read: suspend () -> T): T {
        requireMarginNoteCurrent(current)
        return try { read() }
        catch (error: ApiCallException) {
            if (error.statusCode == 401 || error.statusCode == 403)
                throw CancellationException("Margin note private read refused")
            throw error
        } finally { requireMarginNoteCurrent(current) }
    }
}

internal val marginNoteHistoryScopes = setOf(
    "overview-stats",
    io.tripventory.shared.offline.OfflineReadCache.KEY_FLIGHTS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE,
    io.tripventory.shared.offline.OfflineReadCache.KEY_VISITS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_VISIT_TIMELINE,
    io.tripventory.shared.offline.OfflineReadCache.KEY_ROAD_TRIPS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_COUNTRIES_PROGRESS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_COLLECTIONS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS,
)

/** Bound only to the actual live StoryScope; injected unscoped authenticated implementations fail closed. */
internal fun marginNoteReads(
    logbook: LogbookApi?, flights: FlightApi?, travel: TravelDataApi, airports: AirportDirectoryApi?,
    owner: StoryScope?, current: () -> Boolean,
    loadOnThisDay: suspend (LogbookApi, String) -> OnThisDayPageDto = { api, date -> api.onThisDay(date) },
    loadMarginalia: suspend (TravelDataApi) -> MarginaliaSummaryDto? = { it.marginalia() },
): MarginNoteReads {
    if (owner == null) return ApiMarginNoteReads(logbook, flights, travel, airports, current, loadMarginalia, loadOnThisDay)
    val tokens = object : AccessTokenProvider {
        override suspend fun accessTokenOrNull(): String? {
            requireMarginNoteCurrent(current)
            return owner.tokens.accessTokenOrNull().also { requireMarginNoteCurrent(current) }
        }
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
            requireMarginNoteCurrent(current)
            return owner.tokens.refreshAccessTokenAfterUnauthorized(failedToken).also { requireMarginNoteCurrent(current) }
        }
    }
    return ApiMarginNoteReads(
        (logbook as? KtorLogbookApi)?.forMarginNote(owner, tokens),
        flights?.forMarginNoteLogin({ owner.current() && owner.owns(it) }, tokens),
        travel.forMarginNoteLogin({ owner.current() && owner.owns(it) }, tokens),
        (airports as? KtorAirportDirectoryApi)?.forMarginNote(owner, tokens),
        current,
        loadMarginalia,
        loadOnThisDay,
    )
}
