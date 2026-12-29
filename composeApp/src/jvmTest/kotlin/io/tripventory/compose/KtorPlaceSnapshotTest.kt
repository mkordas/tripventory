package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.offline.SessionCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceSnapshotFetch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KtorPlaceSnapshotTest {
    private val snapshotJson = """
        {
          "version": "plv1",
          "places": [
            {
              "geoEntityId": "20000000-0000-4000-8000-000000000003",
              "entityType": "CITY",
              "name": "Paris",
              "countryName": "France",
              "countryIso3": "FRA",
              "lifecycleStatus": "ACTIVE",
              "latitude": 48.8566,
              "longitude": 2.3522,
              "categoryCode": null,
              "rarityTier": "COMMON",
              "withinCityBoundaryParentId": null,
              "parentCountryIds": ["10000000-0000-4000-8000-000000000003"],
              "worldSetCodes": ["NATIONAL_CAPITALS", "WORLD_TOP_CITIES_250"],
              "searchRank": 2100000
            }
          ]
        }
    """.trimIndent()

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Test
    fun `disconnect during startup delay skips the snapshot and reconnect permits refresh`() = runTest {
        val store = PlaceLocalStore(SessionCacheStorage())
        var reads = 0
        val sync = PlaceCatalogSync({ reads++; PlaceSnapshotFetch.NotModified }, store)
        val catalogue = PlaceOfflineCatalogue(store, sync, Dispatchers.Unconfined)
        val previous = OfflineMode.disconnected.value
        try {
            OfflineMode.disconnected.value = false
            val pending = launch(start = CoroutineStart.UNDISPATCHED) { catalogue.refreshInBackground() }
            OfflineMode.disconnected.value = true
            pending.join()
            assertEquals(0, reads)

            OfflineMode.disconnected.value = false
            catalogue.refreshInBackground()
            assertEquals(1, reads)
        } finally {
            OfflineMode.disconnected.value = previous
        }
    }

    @Test
    fun `disconnect during token acquisition prevents snapshot transport`() = runBlocking {
        var requests = 0
        val client = testClient(MockEngine {
            requests++
            respond("", HttpStatusCode.NotModified)
        })
        val previous = OfflineMode.disconnected.value
        try {
            OfflineMode.disconnected.value = false
            val tokens = AccessTokenProvider {
                yield()
                OfflineMode.disconnected.value = true
                "token"
            }
            val api = KtorTravelDataApi(client, "https://api.tripventory.test", accessTokens = tokens)
            assertFailsWith<IOException> { api.placeSnapshot("plv1") }
            assertEquals(0, requests)
        } finally {
            OfflineMode.disconnected.value = previous
            client.close()
        }
    }

    @Test
    fun `place snapshot downloads without If-None-Match the first time and decodes the body`() = runBlocking {
        var ifNoneMatch: String? = "unset"
        var path = ""
        val client = testClient(MockEngine { request ->
            path = request.url.encodedPath
            ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
            respond(snapshotJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val result = KtorTravelDataApi(client, "https://api.tripventory.test").placeSnapshot(null)
            assertEquals("/api/v1/places/snapshot", path)
            assertEquals(null, ifNoneMatch)
            val snapshot = (result as PlaceSnapshotFetch.Updated).snapshot
            assertEquals("plv1", snapshot.version)
            assertEquals("Paris", snapshot.places.single().name)
            assertEquals(listOf("NATIONAL_CAPITALS", "WORLD_TOP_CITIES_250"), snapshot.places.single().worldSetCodes)
        } finally {
            client.close()
        }
    }

    @Test
    fun `place snapshot sends quoted If-None-Match and maps 304 to NotModified`() = runBlocking {
        var ifNoneMatch: String? = null
        val client = testClient(MockEngine { request ->
            ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
            respond("", HttpStatusCode.NotModified)
        })
        try {
            val result = KtorTravelDataApi(client, "https://api.tripventory.test").placeSnapshot("plv1")
            assertEquals("\"plv1\"", ifNoneMatch)
            assertEquals(PlaceSnapshotFetch.NotModified, result)
        } finally {
            client.close()
        }
    }

    @Test
    fun `place snapshot server error becomes ApiCallException`() = runBlocking {
        val client = testClient(MockEngine {
            respond("{}", HttpStatusCode.InternalServerError, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val error = assertFailsWith<ApiCallException> {
                KtorTravelDataApi(client, "https://api.tripventory.test").placeSnapshot("plv1")
            }
            assertEquals(500, error.statusCode)
        } finally {
            client.close()
        }
    }
}
