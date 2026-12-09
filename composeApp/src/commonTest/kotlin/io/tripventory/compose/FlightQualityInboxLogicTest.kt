package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.FlightQualityIssueDto
import io.tripventory.shared.api.FlightQualityProposedCorrectionDto
import io.tripventory.shared.domain.FlightQualityDetailCode
import io.tripventory.shared.domain.FlightQualityProposalCode
import io.tripventory.shared.domain.FlightQualityRuleId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightQualityInboxLogicTest {
    @Test
    fun `every deterministic rule ID, detail code and proposal code localizes in all 7 shipped locales`() {
        val sampleIssues = listOf(
            sampleIssue(FlightQualityRuleId.MISSING_AIRPORT.name, FlightQualityDetailCode.AIRPORT_MISSING_COORDINATES, listOf("FRA")),
            sampleIssue(FlightQualityRuleId.MISSING_AIRPORT.name, FlightQualityDetailCode.AIRPORT_MISSING_IATA, listOf("KRK")),
            sampleIssue(FlightQualityRuleId.MISSING_AIRPORT.name, FlightQualityDetailCode.AIRPORT_DEPRECATED, listOf("SXF")),
            sampleIssue(FlightQualityRuleId.MISSING_AIRPORT.name, FlightQualityDetailCode.CSV_UNKNOWN_AIRPORT, listOf("3", "ZZZ")),
            sampleIssue(FlightQualityRuleId.IMPOSSIBLE_DURATION.name, FlightQualityDetailCode.DURATION_TOO_SHORT, listOf("5")),
            sampleIssue(FlightQualityRuleId.IMPOSSIBLE_DURATION.name, FlightQualityDetailCode.DURATION_TOO_LONG, listOf("1600")),
            sampleIssue(FlightQualityRuleId.IMPOSSIBLE_DURATION.name, FlightQualityDetailCode.SPEED_IMPLAUSIBLE, listOf("6900", "60", "6900")),
            sampleIssue(FlightQualityRuleId.IMPOSSIBLE_DURATION.name, FlightQualityDetailCode.CSV_INVALID_ROUTE_TIME, listOf("4")),
            sampleIssue(FlightQualityRuleId.AMBIGUOUS_ZONE.name, FlightQualityDetailCode.GENERIC_UTC_ZONE, listOf("UTC", "Europe/Warsaw")),
            sampleIssue(FlightQualityRuleId.AMBIGUOUS_ZONE.name, FlightQualityDetailCode.ZONE_MISMATCH, listOf("Europe/London", "Europe/Berlin")),
            sampleIssue(FlightQualityRuleId.AMBIGUOUS_ZONE.name, FlightQualityDetailCode.DST_OVERLAP, listOf("2025-10-26T02:30", "Europe/Warsaw")),
            sampleIssue(FlightQualityRuleId.AMBIGUOUS_ZONE.name, FlightQualityDetailCode.CSV_INVALID_TIME_ZONE, listOf("5")),
            sampleIssue(FlightQualityRuleId.UNCONFIRMED_IMPORT.name, FlightQualityDetailCode.UNCONFIRMED_CSV_FLIGHT, listOf("LO381"))
        )
        val proposals = listOf(
            FlightQualityProposedCorrectionDto(FlightQualityProposalCode.CONFIRM_AS_COMPLETED),
            FlightQualityProposedCorrectionDto(FlightQualityProposalCode.CONFIRM_AS_PLANNED),
            FlightQualityProposedCorrectionDto(FlightQualityProposalCode.ALIGN_AIRPORT_TIME_ZONE)
        )

        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            FlightQualityRuleId.entries.forEach { rule ->
                val label = FlightQualityInboxLogic.localizedRuleLabel(strings, rule.name)
                assertFalse(label == rule.name, "Expected localized rule label for ${rule.name} in ${locale.code}")
                assertFalse("{" in label)
            }
            sampleIssues.forEach { issue ->
                val detail = FlightQualityInboxLogic.localizedDetail(strings, issue)
                assertFalse(detail == issue.detailCode, "Expected localized detail for ${issue.detailCode} in ${locale.code}")
                assertFalse("{" in detail, "Unexpanded placeholder in ${locale.code}: $detail")
            }
            proposals.forEach { proposal ->
                val text = FlightQualityInboxLogic.localizedProposal(strings, proposal)
                assertFalse(proposal.summaryCode in text)
                assertFalse("{" in text, "Unexpanded placeholder in ${locale.code}: $text")
            }
        }
    }

    @Test
    fun `KtorFlightApi calls quality inbox list, resolve, dismiss and reopen endpoints`() = runTest {
        val seen = mutableListOf<Pair<HttpMethod, String>>()
        val issueJson = """
            {
              "id": "11111111-1111-4111-8111-111111111111",
              "ruleId": "UNCONFIRMED_IMPORT",
              "severity": "MEDIUM",
              "status": "OPEN",
              "targetKind": "FLIGHT",
              "flightId": "22222222-2222-4222-8222-222222222222",
              "flightNumber": "LO381",
              "originIata": "KRK",
              "destinationIata": "FRA",
              "departureLocal": "2025-05-01T08:00",
              "detailCode": "UNCONFIRMED_CSV_FLIGHT",
              "detailArgs": ["LO381"],
              "proposedCorrection": {
                "summaryCode": "CONFIRM_AS_COMPLETED",
                "targetStatus": "COMPLETED"
              },
              "createdAt": "2025-05-01T10:00:00Z",
              "updatedAt": "2025-05-01T10:00:00Z"
            }
        """.trimIndent()
        val mockEngine = MockEngine { request ->
            seen += request.method to request.url.encodedPathAndQuery
            val body = when {
                request.url.encodedPath.endsWith("/quality-inbox/refresh") ->
                    """{"openCount":1,"resolvedCount":0,"dismissedCount":0,"countsByRule":{"UNCONFIRMED_IMPORT":1},"issues":[$issueJson]}"""
                request.url.encodedPath.endsWith("/resolve") ->
                    issueJson.replace("\"OPEN\"", "\"RESOLVED\"")
                request.url.encodedPath.endsWith("/dismiss") ->
                    issueJson.replace("\"OPEN\"", "\"DISMISSED\"")
                request.url.encodedPath.endsWith("/reopen") ->
                    issueJson
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
            respond(
                content = body,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val http = HttpClient(mockEngine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        val api = KtorFlightApi(http, "https://api.example.test", languageTag = "pl")

        val inbox = api.flightQualityInbox(status = "OPEN", ruleId = "UNCONFIRMED_IMPORT")
        assertEquals(1, inbox.openCount)
        assertEquals("UNCONFIRMED_IMPORT", inbox.issues.single().ruleId)

        val resolved = api.resolveFlightQualityIssue("11111111-1111-4111-8111-111111111111", applyProposedCorrection = true)
        assertEquals("RESOLVED", resolved.status)

        val dismissed = api.dismissFlightQualityIssue("11111111-1111-4111-8111-111111111111", reason = "later")
        assertEquals("DISMISSED", dismissed.status)

        val reopened = api.reopenFlightQualityIssue("11111111-1111-4111-8111-111111111111")
        assertEquals("OPEN", reopened.status)

        assertTrue(seen.any { it.first == HttpMethod.Post && it.second == "/api/v1/flights/quality-inbox/refresh?status=OPEN&ruleId=UNCONFIRMED_IMPORT" })
        assertTrue(seen.any { it.first == HttpMethod.Post && it.second == "/api/v1/flights/quality-inbox/11111111-1111-4111-8111-111111111111/resolve" })
        assertTrue(seen.any { it.first == HttpMethod.Post && it.second == "/api/v1/flights/quality-inbox/11111111-1111-4111-8111-111111111111/dismiss" })
        assertTrue(seen.any { it.first == HttpMethod.Post && it.second == "/api/v1/flights/quality-inbox/11111111-1111-4111-8111-111111111111/reopen" })
    }

    @Test
    fun `rarity tier styling applies only when importing uncommon through mythic active airports`() {
        fun airport(iata: String, passengers: Long?, status: String = "ACTIVE") =
            io.tripventory.shared.api.AirportSnapshotEntryDto(
                geoEntityId = "id-$iata",
                iataCode = iata,
                name = "$iata Airport",
                lifecycleStatus = status,
                annualPassengers = passengers
            )

        val common = airport("FRA", 60_000_000L)
        val uncommon = airport("GDN", 2_500_000L)
        val mythic = airport("INU", 5_000L)
        val closed = airport("TXL", 5_000L, status = "CLOSED")

        assertEquals(null, rarestFlightRarityTier(common, common))
        assertEquals(null, rarestFlightRarityTier(common, closed))
        assertEquals(io.tripventory.shared.domain.CountryRarity.UNCOMMON, rarestFlightRarityTier(common, uncommon))
        assertEquals(io.tripventory.shared.domain.CountryRarity.MYTHIC, rarestFlightRarityTier(common, mythic))
        assertEquals(io.tripventory.shared.domain.CountryRarity.MYTHIC, rarestFlightRarityTier(uncommon, mythic))
    }

    private fun sampleIssue(ruleId: String, detailCode: String, args: List<String>) = FlightQualityIssueDto(
        id = "11111111-1111-4111-8111-111111111111",
        ruleId = ruleId,
        severity = "MEDIUM",
        status = "OPEN",
        targetKind = "FLIGHT",
        flightNumber = "LO381",
        originIata = "KRK",
        destinationIata = "FRA",
        departureLocal = "2025-05-01T08:00",
        detailCode = detailCode,
        detailArgs = args,
        createdAt = "2025-05-01T10:00:00Z",
        updatedAt = "2025-05-01T10:00:00Z"
    )
}
