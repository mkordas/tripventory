package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.BoardRadarDto
import io.tripventory.shared.api.AirportConnectionFlightsPageDto
import io.tripventory.shared.api.AirportConnectionsDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.api.LostToTimeShelfDto
import kotlinx.serialization.json.Json

interface AirportDirectoryApi {
    suspend fun searchDirectory(query: String, limit: Int = 15): List<AirportDirectoryItemDto>
    suspend fun airportProfile(identifier: String): AirportProfileDto
    suspend fun boardRadar(origin: String, destination: String, number: String, departure: String?): BoardRadarDto? = null
    /** TV-358: the signed-in user's own top direct connections at one airport; throws offline so the caller falls back to its cache. */
    suspend fun airportConnections(airportId: String): AirportConnectionsDto =
        throw UnsupportedOperationException("Airport connections are not supported by this AirportDirectoryApi")
    suspend fun airportConnectionFlights(airportId: String, otherAirportId: String, page: Int = 0, size: Int = 20): AirportConnectionFlightsPageDto =
        throw UnsupportedOperationException("Airport connections are not supported by this AirportDirectoryApi")
    /** TV-347: the user's private pre-closure contacts with vaulted airports. */
    suspend fun lostToTime(): LostToTimeShelfDto = LostToTimeShelfDto()
}

class KtorAirportDirectoryApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : AirportDirectoryApi {

    override suspend fun searchDirectory(query: String, limit: Int): List<AirportDirectoryItemDto> = call { token ->
        http.get("$baseUrl/api/v1/airports/directory") {
            auth(token)
            parameter("query", query)
            parameter("limit", limit)
        }.body()
    }

    override suspend fun airportProfile(identifier: String): AirportProfileDto = call { token ->
        http.get("$baseUrl/api/v1/airports/$identifier") { auth(token) }.body()
    }

    override suspend fun boardRadar(origin: String, destination: String, number: String, departure: String?): BoardRadarDto = call { token ->
        http.get("$baseUrl/api/v1/airports/board/radar") {
            auth(token)
            parameter("origin", origin)
            parameter("destination", destination)
            parameter("number", number)
            departure?.let { parameter("departure", it) }
        }.body()
    }

    override suspend fun airportConnections(airportId: String): AirportConnectionsDto = call { token ->
        http.get("$baseUrl/api/v1/airports/$airportId/connections") { auth(token) }.body()
    }

    override suspend fun airportConnectionFlights(airportId: String, otherAirportId: String, page: Int, size: Int): AirportConnectionFlightsPageDto = call { token ->
        http.get("$baseUrl/api/v1/airports/$airportId/connections/$otherAirportId/flights") {
            auth(token)
            parameter("page", page)
            parameter("size", size)
        }.body()
    }

    override suspend fun lostToTime(): LostToTimeShelfDto = call { token ->
        http.get("$baseUrl/api/v1/airports/lost-to-time") { auth(token) }.body()
    }

    private fun io.ktor.client.request.HttpRequestBuilder.auth(token: String?) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, languageTag)
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        withAccessTokenRetry(accessTokens, block)
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    }


    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorAirportDirectoryApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(json) }
            }
            return KtorAirportDirectoryApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
