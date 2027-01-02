package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AchievementElevationExtremeDto
import io.tripventory.shared.api.AchievementElevationSiteDto
import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.HereNowRequestDto
import io.tripventory.shared.api.RegionalCollectionDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorTravelDataApiTest {
    @Test
    fun `rarest finds use the owner dashboard endpoint and preserve canonical identity`() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("/api/v1/dashboard/rarest-finds", request.url.encodedPath)
            assertEquals("pl-PL", request.headers[HttpHeaders.AcceptLanguage])
            respond(
                content = """{"items":[{"geoEntityId":"canonical-airport","kind":"AIRPORT","name":"Historic","tier":"MYTHIC","vaulted":true}]}""",
                status = HttpStatusCode.OK, headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val row = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl-PL").rarestFinds().items.single()
            assertEquals("canonical-airport", row.geoEntityId)
            assertTrue(row.vaulted)
        } finally {
            client.close()
        }
    }

    @Test
    fun `set member pages send filters and cursors and decode the backend response`() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("/api/v1/collections/set-1/members", request.url.encodedPath)
            assertEquals("MISSING", request.url.parameters["filter"])
            assertEquals("24", request.url.parameters["limit"])
            assertEquals("opaque+cursor", request.url.parameters["cursor"])
            assertEquals("pl", request.headers[HttpHeaders.AcceptLanguage])
            respond(
                content = """{"items":[{"geoEntityId":"g1","entityType":"ATTRACTION","name":"Wieża","visited":false,"addedAt":"2026-01-01T00:00:00Z"}],"nextCursor":"next","editionToken":7}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val page = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl")
                .setMembersPage("set-1", "MISSING", "opaque+cursor", 24)
            assertEquals(7L, page.editionToken)
            assertEquals("next", page.nextCursor)
            assertEquals("Wieża", page.items.single().name)
        } finally {
            client.close()
        }
    }

    @Test
    fun `memory hunt pages send the cursor and decode places`() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("/api/v1/entities/e1/memory-hunt", request.url.encodedPath)
            assertEquals("30", request.url.parameters["limit"])
            assertEquals("3:abc", request.url.parameters["cursor"])
            respond(
                content = """{"items":[{"geoEntityId":"g1","name":"Wieża","categoryCode":"LANDMARK","categoryCodes":["LANDMARK","CASTLE"],"sets":[{"collectionId":"s1","name":"UNESCO World Heritage"}],"artKey":"castle"}],"nextCursor":"4:def"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val page = KtorTravelDataApi(client, "https://api.tripventory.test").memoryHunt("e1", "3:abc", 30)
            assertEquals("4:def", page.nextCursor)
            assertEquals("Wieża", page.items.single().name)
            assertEquals(listOf("LANDMARK", "CASTLE"), page.items.single().categoryCodes)
            assertEquals("UNESCO World Heritage", page.items.single().sets.single().name)
            assertEquals("castle", page.items.single().artKey)
        } finally {
            client.close()
        }
    }

    @Test
    fun `topSightsProgress decodes compact visited IDs payload`() = runBlocking {
        var path = ""
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            respond(
                content = """{"collectionCode":"TOP_1000_SIGHTS","totalCount":15,"visitedGeoEntityIds":["sight-1"]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val progress = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl").topSightsProgress()
            assertEquals("/api/v1/sights/top-1000/progress", path)
            assertEquals("TOP_1000_SIGHTS", progress.collectionCode)
            assertEquals(15, progress.totalCount)
            assertEquals(listOf("sight-1"), progress.visitedGeoEntityIds)
        } finally {
            client.close()
        }
    }

    @Test
    fun `listUnescoSights reads the UNESCO set with transboundary and serial counts`() = runBlocking {
        var path: String? = null
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            respond(
                content = """[{"catalogEntryId":"e1","geoEntityId":"g1","rank":1,"categoryCode":"LANDMARK","name":"Alps","countryName":"Austria, Italy","visited":false,"countryCount":2,"componentCount":12}]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val item = KtorTravelDataApi(client, "https://api.tripventory.test").listUnescoSights().single()
            assertEquals("/api/v1/sights/unesco", path)
            assertEquals(2, item.countryCount)
            assertEquals(12, item.componentCount)
        } finally {
            client.close()
        }
    }

    @Test
    fun `listTopSights propagates Accept-Language and maps errors to ApiCallException`() = runBlocking {
        var acceptLanguage: String? = null
        val engine = MockEngine { request ->
            acceptLanguage = request.headers[HttpHeaders.AcceptLanguage]
            respond(
                content = """
                    [
                      {
                        "catalogEntryId": "entry-5",
                        "geoEntityId": "geo-5",
                        "rank": 5,
                        "categoryCode": "CULTURAL",
                        "name": "Koloseum",
                        "countryName": "Włochy",
                        "visited": true
                      }
                    ]
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val items = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl-PL").listTopSights()
            assertEquals("pl-PL", acceptLanguage)
            assertEquals(1, items.size)
            assertEquals("Koloseum", items.single().name)
            assertEquals("Włochy", items.single().countryName)
            assertTrue(items.single().visited)
        } finally {
            client.close()
        }

        val errorEngine = MockEngine {
            respond(
                content = """{"code":"UNAUTHORIZED","message":"Sign in required"}""",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val errorClient = testClient(errorEngine)
        try {
            val ex = assertFailsWith<ApiCallException> {
                KtorTravelDataApi(errorClient, "https://api.tripventory.test").topSightsProgress()
            }
            assertEquals(401, ex.statusCode)
        } finally {
            errorClient.close()
        }
    }

    @Test
    fun `listVisitTimeline reads the dedicated timeline endpoint and preserves event provenance`() = runBlocking {
        var path = ""
        var acceptLanguage: String? = null
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            acceptLanguage = request.headers[HttpHeaders.AcceptLanguage]
            respond(
                content = """[
                    {
                      "id":"stop:stop-1",
                      "eventType":"TRANSPORT_STOP",
                      "activityId":"activity-1",
                      "geoEntityId":"city-1",
                      "placeName":"Lisbon",
                      "startsOn":"2024-06-10",
                      "endsOn":"2024-06-11",
                      "precision":"DATE_RANGE",
                      "source":"HISTORICAL_TRANSPORT_STOP",
                      "confidence":"EXPLICIT_SAVED_STOP",
                      "relatedActivityTitle":"Portugal by train",
                      "travelMode":"TRAIN",
                      "stopOrdinal":0
                    }
                ]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val entries = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl-PL").listVisitTimeline()
            assertEquals("/api/v1/visits/timeline", path)
            assertEquals("pl-PL", acceptLanguage)
            assertEquals(1, entries.size)
            assertEquals("TRANSPORT_STOP", entries.single().eventType)
            assertEquals("EXPLICIT_SAVED_STOP", entries.single().confidence)
            assertEquals("TRAIN", entries.single().travelMode)
            assertEquals("2024-06-10", entries.single().startsOn)
        } finally {
            client.close()
        }
    }

    @Test
    fun `updateVisit patches with the row version and a 409 surfaces as a stale conflict`() = runBlocking {
        var method = ""
        var path = ""
        var body = ""
        val ok = MockEngine { request ->
            method = request.method.value; path = request.url.encodedPath
            body = (request.body as io.ktor.http.content.TextContent).text
            respond(
                """{"id":"v1","activityId":"a1","geoEntityId":"g1","placeName":"Lisbon","precision":"UNKNOWN","source":"MANUAL_USER","rowVersion":4}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(ok)
        try {
            val updated = KtorTravelDataApi(client, "https://api.tripventory.test")
                .updateVisit("v1", io.tripventory.shared.api.UpdateVisitRequestDto(3, "UNKNOWN", notes = ""))
            assertEquals("PATCH", method)
            assertEquals("/api/v1/visits/v1", path)
            assertTrue(body.contains("\"rowVersion\":3") && !body.contains("startsOn"))
            assertEquals(4, updated.rowVersion)
        } finally { client.close() }
        val conflict = testClient(MockEngine {
            respond("""{"detail":"changed elsewhere"}""", HttpStatusCode.Conflict, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val error = assertFailsWith<ApiCallException> {
                KtorTravelDataApi(conflict, "https://api.tripventory.test").updateVisit("v1", io.tripventory.shared.api.UpdateVisitRequestDto(2, "YEAR"))
            }
            assertTrue(VisitEditLogic.isStale(error))
        } finally { conflict.close() }
    }

    @Test
    fun `deleteVisit and restoreActivity call the soft delete and restore endpoints`() = runBlocking {
        val calls = mutableListOf<String>()
        val client = testClient(MockEngine { request ->
            calls += "${request.method.value} ${request.url.encodedPath}"
            respond("", HttpStatusCode.NoContent)
        })
        try {
            val api = KtorTravelDataApi(client, "https://api.tripventory.test")
            api.deleteVisit("v1")
            api.restoreActivity("a1")
            assertEquals(listOf("DELETE /api/v1/visits/v1", "POST /api/v1/activities/a1/restore"), calls)
        } finally { client.close() }
    }

    @Test
    fun `attraction achievements list confirm and revoke use the sight achievement endpoints`() = runBlocking {
        val calls = mutableListOf<String>()
        val client = testClient(MockEngine { request ->
            calls += "${request.method.value} ${request.url.encodedPath} ${request.headers[HttpHeaders.AcceptLanguage]}"
            if (request.method.value == "GET") respond(
                """[{"slug":"summit","title":"Szczyt","criterion":"c","confirmation":{"id":"c1","confirmedAt":"2026-12-10T10:00:00Z",
                    "observation":{"observedOn":"2019-08-03","observedElevationMeters":4300}}},{"slug":"x","title":"X","criterion":"c"}]""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")
            ) else respond("", HttpStatusCode.NoContent)
        })
        try {
            val api = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl")
            val items = api.attractionAchievements("p1")
            assertEquals(4300, items[0].confirmation?.observation?.observedElevationMeters)
            assertEquals(null, items[1].confirmation)
            api.confirmAttractionAchievement("p1", "summit", io.tripventory.shared.api.AchievementObservationDto("2019-08-03"))
            api.revokeAttractionAchievement("p1", "summit")
            assertEquals(
                listOf(
                    "GET /api/v1/sights/p1/achievements pl",
                    "PUT /api/v1/sights/p1/achievements/summit/confirmation pl",
                    "DELETE /api/v1/sights/p1/achievements/summit/confirmation pl",
                ),
                calls
            )
        } finally { client.close() }
    }

    @Test
    fun `records reopen without a stale elevation when a successful change is followed by an unavailable read`() = runBlocking {
        var failWrites = false
        val client = testClient(MockEngine { request ->
            if (request.method.value == "GET" || failWrites) respond("", HttpStatusCode.ServiceUnavailable)
            else respond("", HttpStatusCode.NoContent)
        })
        try {
            val storage = object : OfflineCacheStorage {
                private val rows = mutableMapOf<String, String>()
                override fun getStringOrNull(key: String) = rows[key]
                override fun putString(key: String, value: String) { rows[key] = value }
                override fun remove(key: String) { rows.remove(key) }
            }
            val key = OfflineReadCache.KEY_OBSERVED_ELEVATIONS
            val serializer = AchievementElevationExtremaDto.serializer()
            val old = AchievementElevationExtremaDto(
                highest = AchievementElevationExtremeDto(2800, 1, listOf(AchievementElevationSiteDto("p1", "Peak")))
            )
            val active = OfflineReadCache(storage, namespace = "active")
            val other = OfflineReadCache(storage, namespace = "other")
            val reads = KtorTravelDataApi(client, "https://api.tripventory.test")
            val writes = reads.invalidateObservedElevationsAfterAchievementWrites(active)
            fun reopenedRecords() = buildPersonalRecords(
                airports = emptyList(), visitedAirportIds = emptySet(), flights = emptyList(), aircraftTypes = emptyList(),
                countryProgress = null, sights = emptyList(), timeline = emptyList(), trips = emptyList(),
                observedElevations = OfflineReadCache(storage, namespace = "active").load(key, serializer),
            )

            other.save(key, serializer, old)
            active.save(key, serializer, old)
            failWrites = true
            assertFailsWith<ApiCallException> { writes.revokeAttractionAchievement("p1", "summit") }
            assertTrue(reopenedRecords().observedElevations.isNotEmpty(), "failed write must preserve the valid copy")
            failWrites = false

            writes.revokeAttractionAchievement("p1", "summit")
            assertFailsWith<ApiCallException> { reads.attractionElevationExtrema() }
            assertTrue(reopenedRecords().observedElevations.isEmpty(), "an undone feat must not appear on an offline remount")

            active.save(key, serializer, old)
            writes.confirmAttractionAchievement("p1", "summit", AchievementObservationDto(observedElevationMeters = 0))
            assertFailsWith<ApiCallException> { reads.attractionElevationExtrema() }
            assertTrue(reopenedRecords().observedElevations.isEmpty(), "an edited feat must not reappear with old metres")
            assertEquals(old, other.load(key, serializer), "the other account keeps its own cached answer")
        } finally { client.close() }
    }

    @Test
    fun `listTrash reads the trash endpoint`() = runBlocking {
        val client = testClient(MockEngine { request ->
            assertEquals("/api/v1/activities/trash", request.url.encodedPath)
            respond(
                """[{"activityId":"a1","activityType":"VISIT","deletedAt":"2026-12-01T10:00:00Z","purgeAfter":"2026-12-31T10:00:00Z"}]""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")
            )
        })
        try {
            val items = KtorTravelDataApi(client, "https://api.tripventory.test").listTrash()
            assertEquals(listOf("a1"), items.map { it.activityId })
            assertEquals("VISIT", items.single().activityType)
        } finally { client.close() }
    }

    @Test
    fun `detailed airport knowledge opts in and preserves exact identity and absent responses`() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("true", request.url.parameters["includeDetails"])
            assertEquals(listOf("pl"), request.headers.getAll(HttpHeaders.AcceptLanguage))
            when (request.url.encodedPath) {
                "/api/v1/airports/SIN/knowledge" -> respond(
                    content = """{"facts":[],"airportId":"fixture-airport","briefing":{"airportId":"fixture-airport","iata":"SIN"}}""",
                    status = HttpStatusCode.OK, headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                "/api/v1/airports/NOC/knowledge" -> respond("", HttpStatusCode.NoContent)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = testClient(engine)
        try {
            val api = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl")
            val knowledge = requireNotNull(api.airportBriefingKnowledge("SIN"))
            assertEquals("SIN", airportBriefingForIdentity(knowledge, "fixture-airport", "SIN")?.iata)
            assertNull(airportBriefingForIdentity(knowledge, "new-physical-airport", "SIN"))
            assertNull(airportBriefingForIdentity(knowledge.copy(airportId = null), "fixture-airport", "SIN"))
            assertNull(airportBriefingForIdentity(knowledge.copy(briefing = knowledge.briefing?.copy(airportId = "other")), "fixture-airport", "SIN"))
            assertNull(airportBriefingForIdentity(knowledge, "fixture-airport", "KRK"))
            assertNull(api.airportBriefingKnowledge("NOC"))
            assertNull(api.airportBriefingKnowledge("ZZZ"))
        } finally { client.close() }
    }

    @Test
    fun `airportKnowledge decodes facts empty payload and defensive 204 or 404`() = runBlocking {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/airports/SIN/knowledge" -> {
                    assertEquals(listOf("pl"), request.headers.getAll(HttpHeaders.AcceptLanguage))
                    assertNull(request.url.parameters["includeDetails"])
                    respond(
                        content = """{"airportId":"891e74ca-bc9d-344f-8898-033b1e356c7d","facts":[{"code":"SIGNATURE_AMENITY","value":"changi.jewel","localizedText":"Wodospad w terminalu","sourceUrls":["https://example.test/sin"],"verifiedOn":"2026-12-20","stale":false}]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
                "/api/v1/airports/KRK/knowledge" -> {
                    assertEquals(listOf("de"), request.headers.getAll(HttpHeaders.AcceptLanguage))
                    respond(
                        content = """{"facts":[]}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
                "/api/v1/airports/NOC/knowledge" -> respond(
                    content = "",
                    status = HttpStatusCode.NoContent,
                )
                "/api/v1/airports/ERR/knowledge" -> respond(
                    content = "",
                    status = HttpStatusCode.InternalServerError,
                )
                "/api/v1/airports/S%20N%2F1/knowledge" -> respond(
                    content = """{"facts":[]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond(
                    content = "",
                    status = HttpStatusCode.NotFound,
                )
            }
        }
        val client = testClient(engine)
        try {
            val api = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "de")
            val sin = api.airportKnowledge("SIN", "pl")
            assertEquals("SIGNATURE_AMENITY", sin?.facts?.single()?.code)
            assertEquals("changi.jewel", sin?.facts?.single()?.value)
            assertEquals("Wodospad w terminalu", sin?.facts?.single()?.localizedText)
            assertEquals("891e74ca-bc9d-344f-8898-033b1e356c7d", sin?.airportId)
            assertEquals(emptyList(), api.airportKnowledge("KRK", "   ")?.facts)
            assertEquals(emptyList(), api.airportKnowledge("S N/1")?.facts)
            assertNull(api.airportKnowledge("NOC"))
            assertNull(api.airportKnowledge("ZZZ"))
            assertFailsWith<Exception> { api.airportKnowledge("ERR") }
        } finally {
            client.close()
        }
    }

    @Test
    fun `regional reads partition summaries and invalidate late reads without storing private links`() = runBlocking {
        val client = testClient(MockEngine { request ->
            if (request.method.value == "DELETE") return@MockEngine respond("", HttpStatusCode.NoContent)
            if (request.url.encodedPath == "/api/v1/visits" && request.url.parameters["clientMutationId"] == "manual-visit") {
                return@MockEngine respond(
                    """{"id":"visit","activityId":"activity","geoEntityId":"city","placeName":"Fixture",
                       "precision":"EXACT_DAY","source":"MANUAL_USER","rowVersion":0}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            if (request.url.encodedPath.contains("/visits")) return@MockEngine respond("", HttpStatusCode.ServiceUnavailable)
            if (request.url.encodedPath == "/api/v1/live/here-now") return@MockEngine respond(
                """{"visit":{"id":"visit","activityId":"activity","geoEntityId":"city","placeName":"Fixture",
                   "precision":"EXACT_DAY","source":"MANUAL_USER","rowVersion":0},"visitReused":false,
                   "moment":{"kind":"HERE_NOW","status":"SUPPRESSED"}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
            assertEquals("/api/v1/collections/regional/quartet", request.url.encodedPath)
            assertEquals("pl", request.headers[HttpHeaders.AcceptLanguage])
            respond(
                """{"code":"quartet","edition":"v1","state":"COMPLETE","collected":1,"total":1,
                   "members":[{"criterionId":"one","collected":true,"evidence":[{
                     "entityId":"gate","entityType":"AIRPORT","reason":"STAY_LANDING","sourceKind":"FLIGHT",
                     "sourceId":"private-source","path":["gate"],"target":{"kind":"FLIGHT","id":"private-source"}}]}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        try {
            val rows = mutableMapOf<String, String>()
            var beforeRegionalManifest: (() -> Unit)? = null
            var regionalManifestInterruptions = 0
            val storage = object : OfflineCacheStorage {
                override fun getStringOrNull(key: String) = rows[key]
                override fun putString(key: String, value: String) {
                    if (key == "tripventory.store.cache.regional-a.regional_collection.manifest") {
                        val interrupt = beforeRegionalManifest
                        beforeRegionalManifest = null // consume before cleanup can write other manifests
                        if (interrupt != null) {
                            regionalManifestInterruptions++
                            interrupt()
                        }
                    }
                    rows[key] = value
                }
                override fun remove(key: String) { rows.remove(key) }
            }
            val api = KtorTravelDataApi(client, "https://api.example.test", languageTag = "pl")
            val cache = OfflineReadCache(storage, namespace = "regional-a")
            val secondHandle = OfflineReadCache(storage, namespace = "regional-a")
            val other = OfflineReadCache(storage, namespace = "regional-b")
            val result = requireNotNull(cache.refreshRegionalCollection("quartet") { api.regionalPresence("quartet") })
            assertEquals("private-source", result.members.single().evidence.single().target.id)
            assertTrue(rows.values.none { "private-source" in it })
            assertEquals(1, secondHandle.cachedRegionalCollection("quartet", "v1")?.collected)
            assertNull(other.cachedRegionalCollection("quartet", "v1"))
            assertNull(cache.cachedRegionalCollection("quartet", "v2"))
            val writes = api.invalidateRegionalAfterWrites(cache)
            writes.deleteVisit("test-visit")
            assertFailsWith<ApiCallException> { writes.listVisitTimeline() }
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
            cache.refreshRegionalCollection("quartet") { result }
            val live = HereNowRequestDto("city", "2025-01-03T10:00:00Z", "UTC", "00000000-0000-4000-8000-000000000601")
            assertEquals("visit", writes.recordHereNow(live).visit.id)
            assertFailsWith<ApiCallException> { writes.listVisitTimeline() }
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
            cache.refreshRegionalCollection("quartet") { result }
            val manual = io.tripventory.shared.api.CreateVisitRequestDto("city", "EXACT_DAY", "2025-01-03", "2025-01-03")
            assertFailsWith<ApiCallException> { writes.createVisitIdempotent(manual, "failed-visit") }
            assertEquals(1, cache.cachedRegionalCollection("quartet", "v1")?.collected)
            assertEquals("visit", writes.createVisitIdempotent(manual, "manual-visit").id)
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
            beforeRegionalManifest = { secondHandle.clearAll() }
            assertNull(cache.refreshRegionalCollection("quartet") { result })
            assertEquals(1, regionalManifestInterruptions)
            assertNull(beforeRegionalManifest)
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
            cache.refreshRegionalCollection("quartet") { result }
            assertNull(cache.refreshRegionalCollection("quartet") {
                secondHandle.remove(OfflineReadCache.KEY_FLIGHTS)
                result
            })
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
            cache.refreshRegionalCollection("quartet") { result }
            secondHandle.remove(OfflineReadCache.KEY_COUNTRIES_PROGRESS)
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
            assertNull(cache.refreshRegionalCollection("quartet") {
                secondHandle.refreshRegionalCollection("quartet") { RegionalCollectionDto("quartet") }
                result
            })
            assertNull(cache.cachedRegionalCollection("quartet", "v1"))
        } finally {
            client.close()
        }
    }

    @Test
    fun `private lounge requests require account scope and repeated create uses the same operation`() = runBlocking {
        val bodies = mutableListOf<String>()
        val paths = mutableListOf<String>()
        val cardId = "bbc44281-edad-48e1-9c07-590d80a95257"
        val client = testClient(MockEngine { request ->
            paths += "${request.method.value} ${request.url.encodedPath}"
            if (request.method.value == "POST") {
                bodies += (request.body as io.ktor.http.content.TextContent).text
                if (bodies.size == 1) return@MockEngine respond("", HttpStatusCode.ServiceUnavailable)
                return@MockEngine respond(
                    """{"id":"$cardId","program":"PRIORITY_PASS","alias":"Fixture","version":1}""",
                    HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
            if (request.method.value == "DELETE") return@MockEngine respond("", HttpStatusCode.NoContent)
            assertEquals("true", request.url.parameters["includeArchived"])
            respond("""[{"id":"$cardId","program":"PRIORITY_PASS","alias":"Fixture","version":1}]""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = KtorTravelDataApi(client, "https://api.tripventory.test")
            assertFailsWith<IllegalArgumentException> { api.loungeAccess() }
            assertFailsWith<kotlinx.coroutines.CancellationException> { api.forSharingAccount("different-owner").loungeAccess() }
            assertTrue(paths.isEmpty())
            val bound = api.forSharingAccount("local")
            val change = io.tripventory.compose.briefing.LoungeChange.Create(
                io.tripventory.shared.api.UserLoungeAccessDto(id = cardId, program = "PRIORITY_PASS", alias = "Fixture"))
            assertFailsWith<ApiCallException> { change.apply(bound) }
            change.apply(bound)
            assertEquals(2, bodies.size)
            assertEquals(bodies[0], bodies[1])
            assertTrue(bodies.all { it.contains(cardId) })
            assertEquals(cardId, bound.loungeAccess(includeArchived = true).single().id)
            bound.archiveLoungeAccess(cardId)
            assertEquals(listOf("POST /api/v1/me/lounge-access", "POST /api/v1/me/lounge-access",
                "GET /api/v1/me/lounge-access", "DELETE /api/v1/me/lounge-access/$cardId"), paths)
        } finally { client.close() }
    }

    @Test
    fun wifiMeasurementIsAccountBoundAndRetriesExactIntent() = runBlocking {
        val id = "10000000-0000-4000-8000-000000000001"
        val airport = "10000000-0000-4000-8000-000000000002"
        val bodies = mutableListOf<String>()
        val paths = mutableListOf<String>()
        val client = testClient(MockEngine { req ->
            paths += "${req.method.value} ${req.url.encodedPath}"
            if (req.method.value == "DELETE") respond("",HttpStatusCode.NoContent)
            else {
                bodies += (req.body as io.ktor.http.content.TextContent).text
                if (bodies.size == 1) respond("",HttpStatusCode.ServiceUnavailable)
                else respond("""{"id":"$id","airportId":"$airport","networkId":"fixture","retracted":false}""",HttpStatusCode.OK,headersOf(HttpHeaders.ContentType,"application/json"))
            }
        })
        try {
            val api = KtorTravelDataApi(client,"https://api.tripventory.test")
            val req = io.tripventory.shared.api.WifiSpeedReportRequestDto("ALC","fixture",downloadMbps=10.0,manualOverride=true,
                measuredAt="2027-01-02T10:00:00Z",clientMutationId=id,expectedAirportId=airport)
            assertFailsWith<IllegalArgumentException>{api.submitWifiReport(req)}
            assertFailsWith<kotlinx.coroutines.CancellationException>{api.forSharingAccount("other").submitWifiReport(req)}
            assertTrue(paths.isEmpty())
            val bound = api.forSharingAccount("local")
            assertFailsWith<ApiCallException>{bound.submitWifiReport(req)}
            assertEquals(id,bound.submitWifiReport(req).id)
            assertEquals(bodies[0],bodies[1]); assertTrue(bodies[0].contains(airport))
            bound.retractWifiReport(id)
            assertEquals(listOf("POST /api/v1/community/wifi-reports","POST /api/v1/community/wifi-reports","DELETE /api/v1/community/wifi-reports/$id"),paths)
        } finally { client.close() }
    }

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false })
        }
    }
}
