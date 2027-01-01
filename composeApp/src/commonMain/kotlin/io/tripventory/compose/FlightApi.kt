package io.tripventory.compose

import io.tripventory.shared.api.PulseStateDto
import io.tripventory.shared.api.PulseSaveDto
import io.tripventory.shared.api.PulseDeviceDto
import io.tripventory.shared.api.PulseBatchDto

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.put
import io.ktor.client.request.delete
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.HttpStatusCode
import io.ktor.client.request.header
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.offline.airports.AirportSnapshotFetch
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.CountryFlightReasonsDto
import io.tripventory.shared.api.FlightBookingDto
import io.tripventory.shared.api.ManualFlightRequestDto
import io.tripventory.shared.api.FlightLandingDto
import io.tripventory.shared.api.FlightCountryImpactDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightStayOverrideRequestDto
import io.tripventory.shared.api.FlightCorrectionHistoryEntryDto
import io.tripventory.shared.api.FlightNumberSearchRequest
import io.tripventory.shared.api.FlightSearchRequest
import io.tripventory.shared.api.FlightStatisticsDto
import io.tripventory.shared.api.DismissFlightQualityIssueRequestDto
import io.tripventory.shared.api.DiscoveryPromptsResponseDto
import io.tripventory.shared.api.DismissDiscoveryPromptRequestDto
import io.tripventory.shared.api.FlightQualityInboxResponseDto
import io.tripventory.shared.api.FlightQualityIssueDto
import io.tripventory.shared.api.FlightTimelinePageDto
import io.tripventory.shared.api.ResolveFlightQualityIssueRequestDto
import io.tripventory.shared.api.SelectFlightRequest
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException

interface FlightApi {
    suspend fun pulseBatch(): PulseBatchDto? = null
    suspend fun pulseDetail(id: String, before: Long? = null): PulseStateDto? = null
    suspend fun savePulse(id: String, request: PulseSaveDto): PulseStateDto? = null
    suspend fun registerPulse(device: PulseDeviceDto): Boolean = false
    suspend fun removePulse(id: String): Boolean = false
    suspend fun searchAirports(query: String): List<AirportDto>
    /** Downloads the offline airport snapshot; sends [knownVersion] as If-None-Match and maps 304 to NotModified. */
    suspend fun airportSnapshot(knownVersion: String?): AirportSnapshotFetch =
        throw UnsupportedOperationException("Airport snapshot is not supported by this FlightApi")
    suspend fun searchFlights(request: FlightSearchRequest): List<FlightCandidateDto>
    /** Real schedule lookup by flight number and date; no destination needed. */
    suspend fun searchFlightsByNumber(request: FlightNumberSearchRequest): List<FlightCandidateDto> =
        throw UnsupportedOperationException("Flight number search is not supported by this FlightApi")
    suspend fun selectFlight(request: SelectFlightRequest): FlightActivityDto
    suspend fun myFlights(): List<FlightActivityDto>
    /** Historical flights saved with dates only (TV-277). */
    suspend fun myDateOnlyFlights(): List<DateOnlyFlightDto> = emptyList()
    suspend fun flightTimeline(
        page: Int = 0,
        size: Int = 10,
        year: Int? = null,
        timeZoneId: String? = null,
        airline: String? = null,
        airport: String? = null,
        status: String? = null
    ): FlightTimelinePageDto
    suspend fun flightStatistics(timeZoneId: String? = null, year: Int? = null): FlightStatisticsDto
    suspend fun dashboardSummary(timeZoneId: String? = null, year: Int? = null): DashboardSummaryDto
    suspend fun correctFlight(flightId: String, request: FlightCorrectionRequestDto)
    suspend fun flightCorrectionHistory(flightId: String): List<FlightCorrectionHistoryEntryDto> = emptyList()
    /** Dry run of adding a manual flight; null when the server cannot answer (offline), so the add is never blocked. */
    suspend fun flightCountryImpact(request: ManualFlightRequestDto): FlightCountryImpactDto? = null
    /** Private read-only preview for one planned flight; a failure never blocks the saved flight. */
    suspend fun flightPotential(flightId: String): FlightPotentialDto? = null
    /** All versions belong to one read-only preview. Never enqueue or cache it. */
    suspend fun flightPlanPotential(versions: Map<String, Long>): FlightPotentialDto? = null
    suspend fun countryFlightReasons(): List<CountryFlightReasonsDto> = emptyList()
    /** null when the flight has not landed yet or the server cannot answer. */
    suspend fun flightLanding(flightId: String): FlightLandingDto? = null
    suspend fun refreshDetailTimes(flightId: String): io.tripventory.shared.api.FlightDetailTimesDto? = null
    suspend fun flightMedians(flightId: String): io.tripventory.shared.api.FlightDetailTimesDto? = null
    /** Bind journey transport through decorators as well as a direct network client.
     * Local injected/test implementations have no account-token transport to bind.
     */
    fun forJourneyAccount(account: String, canRead: () -> Boolean = { true }): FlightApi = this
    /** Live or historical flight journey telemetry and route state; null when unavailable/404. */
    suspend fun identifyFlightAircraft(flightId: String): io.tripventory.shared.api.FlightJourneyDto? = null
    suspend fun downloadFlightTrack(flightId: String): io.tripventory.shared.api.FlightJourneyDto? = null
    suspend fun flightJourney(flightId: String): io.tripventory.shared.api.FlightJourneyDto? = null
    suspend fun flightBooking(flightId: String): String? = null
    suspend fun setFlightBooking(flightId: String, bookingCode: String?): String? = bookingCode
    /** [mode] is COUNT, TRANSIT or AUTO. */
    suspend fun setFlightStayOverride(flightId: String, mode: String) {}
    suspend fun removeFlight(flightId: String) {}
    suspend fun flightQualityInbox(status: String? = "OPEN", ruleId: String? = null): FlightQualityInboxResponseDto =
        FlightQualityInboxResponseDto()
    suspend fun resolveFlightQualityIssue(issueId: String, applyProposedCorrection: Boolean = true): FlightQualityIssueDto =
        throw UnsupportedOperationException("Flight quality inbox is not supported by this FlightApi")
    suspend fun dismissFlightQualityIssue(issueId: String, reason: String? = null): FlightQualityIssueDto =
        throw UnsupportedOperationException("Flight quality inbox is not supported by this FlightApi")
    suspend fun reopenFlightQualityIssue(issueId: String): FlightQualityIssueDto =
        throw UnsupportedOperationException("Flight quality inbox is not supported by this FlightApi")
    /** TV-256: derived Tier C Discovery Inbox prompts; a pure read. */
    suspend fun discoveryPrompts(radiusKm: Int = 100): DiscoveryPromptsResponseDto = DiscoveryPromptsResponseDto(radiusKm = radiusKm)
    suspend fun dismissDiscoveryPrompt(key: String) {}
    /** TV-264: opt-in AI travel-text parser; proposals stay Tier C until confirmed. */
    suspend fun travelParserAvailable(): Boolean = false
    suspend fun parseTravelText(request: io.tripventory.shared.api.ParseTravelTextRequestDto): io.tripventory.shared.api.ParseTravelTextResponseDto =
        throw UnsupportedOperationException("Travel text parsing is not supported by this FlightApi")
    /** TV-298: true when a flight schedule source is configured, so a proposal can list real flights. */
    suspend fun proposalFlightLookupAvailable(): Boolean = false
    /** TV-298: real flights for a proposal's route and day (a read; the proposal is unchanged). */
    suspend fun proposalFlights(id: String, originAirportId: String?, destinationAirportId: String?, date: String?, wholeCity: Boolean): List<FlightCandidateDto> =
        throw UnsupportedOperationException("Flight lookup is not supported by this FlightApi")
    suspend fun stagedProposals(): List<io.tripventory.shared.api.StagedProposalDto> = emptyList()
    suspend fun dismissProposal(id: String) {}
    suspend fun confirmProposal(id: String, request: io.tripventory.shared.api.ConfirmProposalRequestDto): io.tripventory.shared.api.ProposalConfirmedDto =
        throw UnsupportedOperationException("Proposals are not supported by this FlightApi")
    /** TV-700/701: remembered countries stay Tier C until selected rows are confirmed. */
    suspend fun countryHistoryProposals(): List<io.tripventory.shared.api.CountryHistoryProposalDto> = emptyList()
    suspend fun stageCountryHistory(request: io.tripventory.shared.api.StageCountryHistoryRequestDto): io.tripventory.shared.api.StageCountryHistoryResponseDto =
        throw UnsupportedOperationException("Country history is not supported by this FlightApi")
    suspend fun editCountryHistoryProposal(
        id: String,
        request: io.tripventory.shared.api.EditCountryHistoryRequestDto
    ): io.tripventory.shared.api.CountryHistoryProposalDto =
        throw UnsupportedOperationException("Country history is not supported by this FlightApi")
    suspend fun confirmCountryHistory(request: io.tripventory.shared.api.ConfirmCountryHistoryRequestDto): io.tripventory.shared.api.ConfirmCountryHistoryResponseDto =
        throw UnsupportedOperationException("Country history is not supported by this FlightApi")
    /** TV-256: registers a visit from a Discovery prompt (`POST /api/v1/visits`, user-initiated). */
    suspend fun registerDiscoveryVisit(request: io.tripventory.shared.api.CreateVisitRequestDto) {
        throw UnsupportedOperationException("Registering visits is not supported by this FlightApi")
    }
    /** Live flight state update (`POST /api/v1/flights/{id}/live-state`, TV-1060). */
    suspend fun recordFlightLiveState(
        flightId: String,
        request: io.tripventory.shared.api.FlightLiveStateRequestDto,
    ): io.tripventory.shared.api.FlightLiveStateResponseDto =
        throw UnsupportedOperationException("Live flight state is not supported by this FlightApi")
}

fun interface AccessTokenProvider {
    suspend fun accessTokenOrNull(): String?
    suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? = null
}

internal suspend fun <T> withAccessTokenRetry(
    accessTokens: AccessTokenProvider?,
    request: suspend (token: String?) -> T
): T {
    val initialToken = accessTokens?.accessTokenOrNull()
    return try {
        request(initialToken)
    } catch (error: ClientRequestException) {
        if (error.response.status.value == 401 && accessTokens != null) {
            val refreshed = accessTokens.refreshAccessTokenAfterUnauthorized(initialToken)
            if (refreshed != null && refreshed != initialToken) {
                return request(refreshed)
            }
        }
        throw error
    }
}

class KtorFlightApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en",
    private val journeyExpectedAccount: String? = null,
    private val journeyAccessCurrent: () -> Boolean = { true }
) : FlightApi {
    override suspend fun searchAirports(query: String): List<AirportDto> = call { token ->
        http.get("$baseUrl/api/v1/airports") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            parameter("query", query)
            parameter("limit", 8)
        }.body()
    }

    override suspend fun airportSnapshot(knownVersion: String?): AirportSnapshotFetch = call { token ->
        try {
            val response = http.get("$baseUrl/api/v1/airports/snapshot") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                knownVersion?.let { header(HttpHeaders.IfNoneMatch, "\"$it\"") }
            }
            if (response.status == HttpStatusCode.NotModified) AirportSnapshotFetch.NotModified
            else AirportSnapshotFetch.Updated(response.body<AirportSnapshotDto>())
        } catch (error: RedirectResponseException) {
            // expectSuccess turns every 3xx into an exception; 304 is the normal "unchanged" answer here.
            if (error.response.status == HttpStatusCode.NotModified) AirportSnapshotFetch.NotModified else throw error
        }
    }

    override suspend fun searchFlightsByNumber(request: FlightNumberSearchRequest): List<FlightCandidateDto> = call { token ->
        http.post("$baseUrl/api/v1/flights/search-by-number") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun searchFlights(request: FlightSearchRequest): List<FlightCandidateDto> = call { token ->
        http.post("$baseUrl/api/v1/flights/search") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun selectFlight(request: SelectFlightRequest): FlightActivityDto = call { token ->
        http.post("$baseUrl/api/v1/flights") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun myFlights(): List<FlightActivityDto> = call { token ->
        http.get("$baseUrl/api/v1/flights") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
        }.body()
    }

    override suspend fun myDateOnlyFlights(): List<DateOnlyFlightDto> = call { token ->
        http.get("$baseUrl/api/v1/flights/date-only") {
            header(HttpHeaders.AcceptLanguage, languageTag)
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    override suspend fun flightTimeline(
        page: Int,
        size: Int,
        year: Int?,
        timeZoneId: String?,
        airline: String?,
        airport: String?,
        status: String?
    ): FlightTimelinePageDto = call { token ->
        http.get("$baseUrl/api/v1/flights/timeline") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            parameter("page", page)
            parameter("size", size)
            year?.let { parameter("year", it) }
            timeZoneId?.takeIf(String::isNotBlank)?.let { parameter("timeZone", it) }
            airline?.takeIf(String::isNotBlank)?.let { parameter("airline", it) }
            airport?.takeIf(String::isNotBlank)?.let { parameter("airport", it) }
            status?.takeIf(String::isNotBlank)?.let { parameter("status", it) }
        }.body()
    }

    override suspend fun flightStatistics(timeZoneId: String?, year: Int?): FlightStatisticsDto = call { token ->
        http.get("$baseUrl/api/v1/flights/statistics") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            timeZoneId?.takeIf(String::isNotBlank)?.let { parameter("timeZone", it) }
            year?.let { parameter("year", it) }
        }.body()
    }

    override suspend fun dashboardSummary(timeZoneId: String?, year: Int?): DashboardSummaryDto = call { token ->
        http.get("$baseUrl/api/v1/dashboard/summary") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            timeZoneId?.takeIf(String::isNotBlank)?.let { parameter("timeZone", it) }
            year?.let { parameter("year", it) }
        }.body()
    }

    override suspend fun flightCorrectionHistory(flightId: String): List<FlightCorrectionHistoryEntryDto> = call { token ->
        http.get("$baseUrl/api/v1/flights/$flightId/history") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
        }.body()
    }

    override suspend fun correctFlight(flightId: String, request: FlightCorrectionRequestDto) = call { token ->
        http.patch("$baseUrl/api/v1/flights/$flightId") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        Unit
    }

    override suspend fun flightCountryImpact(request: ManualFlightRequestDto): FlightCountryImpactDto? = call { token ->
        http.post("$baseUrl/api/v1/flights/country-impact") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<FlightCountryImpactDto>()
    }

    override suspend fun flightPotential(flightId: String): FlightPotentialDto = call { token ->
        http.get("$baseUrl/api/v1/flights/$flightId/potential") { authed(token) }.body()
    }

    override suspend fun flightPlanPotential(versions: Map<String, Long>): FlightPotentialDto = call { token ->
        http.post("$baseUrl/api/v1/flights/potential") {
            authed(token)
            contentType(ContentType.Application.Json)
            setBody(FlightPlanRequest(versions.keys.toList(), versions))
        }.body()
    }

    override suspend fun countryFlightReasons(): List<CountryFlightReasonsDto> = call { token ->
        http.get("$baseUrl/api/v1/countries/flight-reasons") { authed(token) }.body()
    }

    override suspend fun flightLanding(flightId: String): FlightLandingDto? = try {
        call { token -> http.get("$baseUrl/api/v1/flights/$flightId/country-stay") { authed(token) }.body<FlightLandingDto>() }
    } catch (error: ApiCallException) {
        if (error.statusCode == 404) null else throw error
    }

    override suspend fun pulseBatch(): PulseBatchDto = call { token ->
        http.get("$baseUrl/api/v1/flights/pulse") { authed(token) }.body<PulseBatchDto>()
    }

    override suspend fun pulseDetail(id: String, before: Long?): PulseStateDto = call { token ->
        val cursor = before?.let { "?before=$it" }.orEmpty()
        http.get("$baseUrl/api/v1/flights/pulse/$id$cursor") { authed(token) }.body<PulseStateDto>()
    }

    override suspend fun savePulse(id: String, request: PulseSaveDto): PulseStateDto = call { token ->
        http.post("$baseUrl/api/v1/flights/pulse/$id") {
            authed(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body<PulseStateDto>()
    }

    override suspend fun registerPulse(device: PulseDeviceDto): Boolean = call { token ->
        http.post("$baseUrl/api/v1/flights/pulse/devices") {
            authed(token)
            contentType(ContentType.Application.Json)
            setBody(device)
        }.status.value in 200..299
    }

    override suspend fun removePulse(id: String): Boolean = call { token ->
        http.delete("$baseUrl/api/v1/flights/pulse/devices/$id") { authed(token) }.status.value in 200..299
    }

    override suspend fun flightMedians(flightId: String): io.tripventory.shared.api.FlightDetailTimesDto = call { token ->
        http.post("$baseUrl/api/v1/flights/$flightId/detail-times?delays=true") { authed(token) }
            .body<io.tripventory.shared.api.FlightDetailTimesDto>()
    }

    override suspend fun refreshDetailTimes(flightId: String): io.tripventory.shared.api.FlightDetailTimesDto = call { token ->
        http.post("$baseUrl/api/v1/flights/$flightId/detail-times") { authed(token) }
            .body<io.tripventory.shared.api.FlightDetailTimesDto>()
    }

    override suspend fun identifyFlightAircraft(flightId: String): io.tripventory.shared.api.FlightJourneyDto = journeyCall { token ->
        http.post("$baseUrl/api/v1/flights/$flightId/journey/identify") { authed(token) }
            .body<io.tripventory.shared.api.FlightJourneyDto>()
    }

    override suspend fun downloadFlightTrack(flightId: String): io.tripventory.shared.api.FlightJourneyDto = journeyCall { token ->
        http.post("$baseUrl/api/v1/flights/$flightId/journey/archive") { authed(token) }
            .body<io.tripventory.shared.api.FlightJourneyDto>()
    }

    override suspend fun flightJourney(flightId: String): io.tripventory.shared.api.FlightJourneyDto? = try {
        journeyCall { token ->
            http.get("$baseUrl/api/v1/flights/$flightId/journey") { authed(token) }
                .body<io.tripventory.shared.api.FlightJourneyDto>()
        }
    } catch (error: ApiCallException) {
        if (error.statusCode == 404) null else throw error
    }

    override suspend fun flightBooking(flightId: String): String? = call { token ->
        http.get("$baseUrl/api/v1/flights/$flightId/booking") { authed(token) }.body<FlightBookingDto>().bookingCode
    }

    override suspend fun setFlightBooking(flightId: String, bookingCode: String?): String? = call { token ->
        http.put("$baseUrl/api/v1/flights/$flightId/booking") {
            authed(token); contentType(ContentType.Application.Json); setBody(FlightBookingDto(bookingCode))
        }.body<FlightBookingDto>().bookingCode
    }

    override suspend fun setFlightStayOverride(flightId: String, mode: String) = call { token ->
        http.put("$baseUrl/api/v1/flights/$flightId/country-stay") {
            authed(token); contentType(ContentType.Application.Json); setBody(FlightStayOverrideRequestDto(mode))
        }
        Unit
    }

    override suspend fun removeFlight(flightId: String) = call { token ->
        http.delete("$baseUrl/api/v1/flights/$flightId") { authed(token) }
        Unit
    }

    override suspend fun flightQualityInbox(status: String?, ruleId: String?): FlightQualityInboxResponseDto = call { token ->
        // POST /refresh re-evaluates and stores findings; plain GET is a pure read.
        http.post("$baseUrl/api/v1/flights/quality-inbox/refresh") {
            authed(token)
            status?.takeIf(String::isNotBlank)?.let { parameter("status", it) }
            ruleId?.takeIf(String::isNotBlank)?.let { parameter("ruleId", it) }
        }.body()
    }

    override suspend fun resolveFlightQualityIssue(issueId: String, applyProposedCorrection: Boolean): FlightQualityIssueDto = call { token ->
        http.post("$baseUrl/api/v1/flights/quality-inbox/$issueId/resolve") {
            authed(token)
            contentType(ContentType.Application.Json)
            setBody(ResolveFlightQualityIssueRequestDto(applyProposedCorrection))
        }.body()
    }

    override suspend fun dismissFlightQualityIssue(issueId: String, reason: String?): FlightQualityIssueDto = call { token ->
        http.post("$baseUrl/api/v1/flights/quality-inbox/$issueId/dismiss") {
            authed(token)
            contentType(ContentType.Application.Json)
            setBody(DismissFlightQualityIssueRequestDto(reason))
        }.body()
    }

    override suspend fun reopenFlightQualityIssue(issueId: String): FlightQualityIssueDto = call { token ->
        http.post("$baseUrl/api/v1/flights/quality-inbox/$issueId/reopen") {
            authed(token)
        }.body()
    }

    override suspend fun discoveryPrompts(radiusKm: Int): DiscoveryPromptsResponseDto = call { token ->
        http.get("$baseUrl/api/v1/flights/discovery-prompts") { authed(token); parameter("radiusKm", radiusKm) }.body()
    }

    override suspend fun travelParserAvailable(): Boolean = call { token ->
        http.get("$baseUrl/api/v1/proposals/travel-text/status") { authed(token) }
            .body<io.tripventory.shared.api.TravelParserStatusDto>().available
    }

    override suspend fun proposalFlightLookupAvailable(): Boolean = call { token ->
        http.get("$baseUrl/api/v1/proposals/travel-text/status") { authed(token) }
            .body<io.tripventory.shared.api.TravelParserStatusDto>().flightLookupAvailable
    }

    override suspend fun proposalFlights(id: String, originAirportId: String?, destinationAirportId: String?, date: String?, wholeCity: Boolean) = call { token ->
        http.get("$baseUrl/api/v1/proposals/$id/flights") {
            authed(token)
            originAirportId?.let { parameter("originAirportId", it) }
            destinationAirportId?.let { parameter("destinationAirportId", it) }
            date?.let { parameter("date", it) }
            parameter("wholeCity", wholeCity)
        }.body<List<FlightCandidateDto>>()
    }

    override suspend fun parseTravelText(request: io.tripventory.shared.api.ParseTravelTextRequestDto) = call { token ->
        http.post("$baseUrl/api/v1/proposals/travel-text") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<io.tripventory.shared.api.ParseTravelTextResponseDto>()
    }

    override suspend fun stagedProposals() = call { token ->
        http.get("$baseUrl/api/v1/proposals") { authed(token) }.body<List<io.tripventory.shared.api.StagedProposalDto>>()
    }

    override suspend fun dismissProposal(id: String) = call { token ->
        http.delete("$baseUrl/api/v1/proposals/$id") { authed(token) }
        Unit
    }

    override suspend fun confirmProposal(id: String, request: io.tripventory.shared.api.ConfirmProposalRequestDto) = call { token ->
        http.post("$baseUrl/api/v1/proposals/$id/confirm") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<io.tripventory.shared.api.ProposalConfirmedDto>()
    }

    override suspend fun countryHistoryProposals() = call { token ->
        http.get("$baseUrl/api/v1/proposals/country-history") { authed(token) }
            .body<List<io.tripventory.shared.api.CountryHistoryProposalDto>>()
    }

    override suspend fun stageCountryHistory(request: io.tripventory.shared.api.StageCountryHistoryRequestDto) = call { token ->
        http.post("$baseUrl/api/v1/proposals/country-history") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<io.tripventory.shared.api.StageCountryHistoryResponseDto>()
    }

    override suspend fun editCountryHistoryProposal(
        id: String,
        request: io.tripventory.shared.api.EditCountryHistoryRequestDto
    ) = call { token ->
        http.put("$baseUrl/api/v1/proposals/country-history/$id") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<io.tripventory.shared.api.CountryHistoryProposalDto>()
    }

    override suspend fun confirmCountryHistory(request: io.tripventory.shared.api.ConfirmCountryHistoryRequestDto) = call { token ->
        http.post("$baseUrl/api/v1/proposals/country-history/confirm") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<io.tripventory.shared.api.ConfirmCountryHistoryResponseDto>()
    }

    override suspend fun dismissDiscoveryPrompt(key: String) = call { token ->
        http.post("$baseUrl/api/v1/flights/discovery-prompts/dismiss") {
            authed(token); contentType(ContentType.Application.Json); setBody(DismissDiscoveryPromptRequestDto(key))
        }
        Unit
    }

    override suspend fun registerDiscoveryVisit(request: io.tripventory.shared.api.CreateVisitRequestDto) = call { token ->
        val saved = http.post("$baseUrl/api/v1/visits") {
            authed(token); contentType(ContentType.Application.Json); setBody(request)
        }.body<io.tripventory.shared.api.VisitEpisodeDto>()
        check(saved.geoEntityId == request.geoEntityId) { "Unexpected visit response" }
        Unit
    }

    override suspend fun recordFlightLiveState(
        flightId: String,
        request: io.tripventory.shared.api.FlightLiveStateRequestDto,
    ): io.tripventory.shared.api.FlightLiveStateResponseDto = call { token ->
        http.post("$baseUrl/api/v1/flights/$flightId/live-state") {
            authed(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    private fun io.ktor.client.request.HttpRequestBuilder.authed(token: String?) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, languageTag)
    }

    override fun forJourneyAccount(account: String, canRead: () -> Boolean): KtorFlightApi =
        KtorFlightApi(http, baseUrl, accessTokens, languageTag, account, canRead)

    private suspend fun checkJourneyAccount(expected: String) {
        currentCoroutineContext().ensureActive()
        val owner = when (val provider = accessTokens) {
            is GoogleAuthProvider -> provider.currentAccountOrNull()?.subject
            null -> previewAccountNamespace(baseUrl) ?: "local"
            else -> null
        }
        if (owner != expected) throw ApiCallException(403, "Flight journey account unavailable")
        if (!journeyAccessCurrent()) throw CancellationException("Flight journey access changed")
    }

    private suspend fun <T> journeyCall(block: suspend (token: String?) -> T): T {
        val expected = journeyExpectedAccount ?: return call(block)
        checkJourneyAccount(expected)
        return try {
            if (OfflineMode.disconnected.value) throw IOException("Flight journey is offline")
            val token = accessTokens?.accessTokenOrNull()
            checkJourneyAccount(expected)
            if (accessTokens != null && token == null) throw ApiCallException(401, "Flight journey account unavailable")
            if (OfflineMode.disconnected.value) throw IOException("Flight journey is offline")
            block(token)
        } catch (error: ClientRequestException) {
            throw apiCallException(error.response.status.value, error.response.bodyAsText())
        } catch (error: ServerResponseException) {
            throw apiCallException(error.response.status.value, error.response.bodyAsText())
        } finally {
            checkJourneyAccount(expected)
        }
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        withAccessTokenRetry(accessTokens, block)
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText()).also {
            it.retryAfterMillis = error.response.headers[HttpHeaders.RetryAfter]?.let(::retryDelayMillis)
        }
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText()).also {
            it.retryAfterMillis = error.response.headers[HttpHeaders.RetryAfter]?.let(::retryDelayMillis)
        }
    }


    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorFlightApi {
            val json = Json {
                ignoreUnknownKeys = true
                explicitNulls = false
                isLenient = false
            }
            val http = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(json) }
            }
            return KtorFlightApi(http, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}

/**
 * A non-2xx API response. [message] is the user-facing text from the problem envelope (localized `detail`, then the
 * server's `reason`), or blank when the body had none; [requestId] is the support code shown next to it (TV-281).
 */
class ApiCallException(val statusCode: Int, override val message: String, val requestId: String? = null) : RuntimeException(message) {
    internal var retryAfterMillis: Long? = null
}

/**
 * Whether a failed mutation should be queued for offline replay: transport failures (anything that is not an
 * [ApiCallException]), request timeout, rate limiting and server errors. Other 4xx responses are final.
 */
fun isRetryableForOffline(error: Throwable): Boolean {
    val statusCode = (error as? ApiCallException)?.statusCode
    return statusCode == null || statusCode == 408 || statusCode == 429 || statusCode >= 500
}

expect fun platformApiBaseUrl(): String

@kotlinx.serialization.Serializable
private data class FlightPlanRequest(val flightIds: List<String>, val expectedVersions: Map<String, Long>)

private fun retryDelayMillis(raw: String): Long? {
    raw.trim().toLongOrNull()?.let { return it.takeIf { seconds -> seconds in 0..Long.MAX_VALUE / 1000 }?.times(1000) }
    return runCatching { raw.fromHttpToGmtDate().timestamp - kotlin.time.Clock.System.now().toEpochMilliseconds() }
        .getOrNull()?.coerceAtLeast(0)
}
