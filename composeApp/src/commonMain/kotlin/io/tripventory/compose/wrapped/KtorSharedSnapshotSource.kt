package io.tripventory.compose.wrapped

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import kotlinx.serialization.json.Json

/** Reads `GET /api/v1/public/snapshots/{token}` with no credentials and no analytics; any non-200 answer is "unavailable". */
internal class KtorSharedSnapshotSource(private val baseUrl: String, private val http: HttpClient = defaultClient()) : SharedSnapshotSource {
    override suspend fun load(token: String): PublicRedactedSnapshotDto? {
        val response: HttpResponse = http.get("$baseUrl/api/v1/public/snapshots/$token")
        return if (response.status.isSuccess()) response.body() else null
    }

    companion object {
        fun defaultClient() = HttpClient {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
    }
}
