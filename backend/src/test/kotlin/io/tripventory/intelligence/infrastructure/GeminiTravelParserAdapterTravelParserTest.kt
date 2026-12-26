package io.tripventory.intelligence.infrastructure

import io.tripventory.intelligence.application.AudioClip
import io.tripventory.intelligence.application.TravelTextExtractionException
import io.tripventory.intelligence.infrastructure.gemini.GeminiTravelParserAdapter
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeminiTravelParserAdapterTravelParserTest {
    private val mapper = JsonMapper.builder().build()
    private val builder = RestClient.builder().baseUrl("https://gemini.test")
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val adapter = GeminiTravelParserAdapter(builder.build(), "test-model", mapper, retryDelayMs = 0)

    private fun answer(json: String): String = mapper.writeValueAsString(
        mapOf("candidates" to listOf(mapOf("content" to mapOf("parts" to listOf(mapOf("text" to json))))))
    )

    @Test
    fun `a connection preserves the missing departure and the second leg`() {
        val travel = GeminiTravelParserAdapter.parse(answer("""{"flights":[{
          "missingOrigin":true,"via":[{"iata":"DXB"}],"destinationIata":"SYD",
          "departureDate":"2024-06-02","departureTime":"09:20","arrivalTime":"13:15"
        }]}"""), mapper)
        val (first, second) = travel.flights
        assertTrue(first.missingOrigin)
        assertEquals("DXB", first.destinationIata)
        assertEquals("DXB", second.originIata)
        assertEquals("SYD", second.destinationIata)
        assertNull(second.departureDate)
        assertNull(first.arrivalTime)
        assertEquals("13:15", second.arrivalTime)
    }

    @Test
    fun `round trip reverses endpoints without copying flight details or inferring the return day`() {
        val travel = GeminiTravelParserAdapter.parse(answer("""{"flights":[{
          "originPlace":"Rome","destinationPlace":"Poland","flightNumber":"XX101",
          "departureTime":"10:20","departureDate":"2024-03-20","roundTrip":true
        }]}"""), mapper)
        val back = travel.flights.last()
        assertEquals(2, travel.flights.size)
        assertEquals("Poland", back.originPlace)
        assertEquals("Rome", back.destinationPlace)
        assertNull(back.flightNumber)
        assertNull(back.departureDate)
        assertNull(back.departureTime)
    }

    @Test
    fun `ground routes retain each city in travel order and do not become flights`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("groundTrips")))
            .andRespond(withSuccess(answer("""{"groundTrips":[{"mode":"TRAIN","stops":[
                {"city":"Kraków","country":"Poland"},{"city":"Vienna","country":"Austria"}]}]}"""), MediaType.APPLICATION_JSON))
        val travel = adapter.extract("Jechałem pociągiem z Krakowa do Wiednia")
        assertTrue(travel.flights.isEmpty())
        assertEquals("TRAIN", travel.groundTrips.single().mode)
        assertEquals(listOf("Kraków", "Vienna"), travel.groundTrips.single().stops.map { it.city })
        server.verify()
    }

    @Test
    fun `boat travel is a sailing without invented flights or dates`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("sailings")))
            .andRespond(withSuccess(answer("""{"sailings":[{"origin":"Gdańsk","destination":"Stockholm","originCountry":"Poland","destinationCountry":"Sweden"}]}"""), MediaType.APPLICATION_JSON))
        val result = adapter.extract("płynąłem z Gdańska do Sztokholmu")
        assertTrue(result.flights.isEmpty() && result.visits.isEmpty())
        val sailing = result.sailings.single()
        assertEquals("Gdańsk", sailing.origin)
        assertEquals("Stockholm", sailing.destination)
        assertNull(sailing.departureDate)
        server.verify()
    }

    @Test
    fun `extracts flights and visits and sends the text once as data`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("LH 400 WAW to FRA")))
            .andRespond(withSuccess(answer("""{"flights":[{"flightNumber":"LH1337","originIata":"WAW","destinationIata":"FRA","departureDate":"2024-05-01","arrivalDate":"2024-05-01","confidence":0.9}],"visits":[{"placeName":"Kraków","date":"2023-07"}]}"""), MediaType.APPLICATION_JSON))

        val result = adapter.extract("LH 400 WAW to FRA on 1 May 2024; Kraków in July 2023")

        assertEquals("WAW", result.flights.single().originIata)
        assertNull(result.flights.single().departureTime)
        assertEquals(0.9, result.flights.single().confidence)
        assertEquals("2023-07", result.visits.single().date)
        server.verify()
    }

    @Test
    fun `skips thought parts and reads the answer text`() {
        val body = mapper.writeValueAsString(
            mapOf("candidates" to listOf(mapOf("content" to mapOf("parts" to listOf(
                mapOf("thought" to true, "text" to "thinking"),
                mapOf("text" to """{"visits":[{"placeName":"Kraków","date":"2023"}]}""")
            )))))
        )
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andRespond(withSuccess(body, MediaType.APPLICATION_JSON))

        assertEquals("2023", adapter.extract("x").visits.single().date)
    }

    @Test
    fun `ignores wrongly typed fields instead of guessing`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andRespond(withSuccess(answer("""{"flights":[{"originIata":42,"confidence":"high"}]}"""), MediaType.APPLICATION_JSON))

        val flight = adapter.extract("x").flights.single()

        assertNull(flight.originIata)
        assertNull(flight.confidence)
    }

    @Test
    fun `reads passenger given names when stated`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andRespond(withSuccess(answer("""{"flights":[{"originIata":"WAW","destinationIata":"FRA","departureDate":"2024-05-01","passengerNames":["Łukasz Nowak","Maria Kowalska"]}],"transcript":"Synthetic pasted booking for Łukasz Nowak"}"""), MediaType.APPLICATION_JSON))

        val parsed = adapter.extractBooking("x")
        assertEquals(listOf("Łukasz Nowak", "Maria Kowalska"), parsed.flights.single().passengerNames)
        assertNull(parsed.transcript, "A text import must not echo the model transcript")
    }

    @Test
    fun `ordinary notes do not ask for or return passenger names`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("Do not extract or output passenger names")))
            .andRespond(withSuccess(answer("""{"flights":[{"originIata":"WAW","destinationIata":"FRA","passengerNames":["Example Synthetic"]}]}"""), MediaType.APPLICATION_JSON))
        assertTrue(adapter.extract("sample note").flights.single().passengerNames.isEmpty())
    }

    @Test
    fun `reads city names when no airport code is stated`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andRespond(withSuccess(answer("""{"flights":[{"originPlace":"London","destinationPlace":"Kraków","departureDate":"2025-05-25"}]}"""), MediaType.APPLICATION_JSON))

        val flight = adapter.extract("z Londynu do Krakowa 25 maja 2025").flights.single()

        assertEquals("London", flight.originPlace)
        assertEquals("Kraków", flight.destinationPlace)
        assertNull(flight.originIata)
        assertNull(flight.arrivalDate)
    }

    @Test
    fun `sends spoken audio inline and returns the transcript`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("inlineData")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("QUJD")))
            .andRespond(withSuccess(answer("""{"visits":[{"placeName":"Paris","date":"2024-07"}],"transcript":"Paris in July"}"""), MediaType.APPLICATION_JSON))

        val result = adapter.extract("", AudioClip("audio/wav", "QUJD"))

        assertEquals("Paris in July", result.transcript)
        server.verify()
    }

    @Test
    fun `rejects unsupported or oversized audio`() {
        assertFailsWith<IllegalArgumentException> { AudioClip("video/mp4", "QUJD") }
        assertFailsWith<IllegalArgumentException> { AudioClip("audio/wav", "A".repeat(3_000_001)) }
    }

    @Test
    fun `retries once when the provider is briefly overloaded`() {
        val url = "https://gemini.test/v1beta/models/test-model:generateContent"
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE))
        server.expect(requestTo(url))
            .andRespond(withSuccess(answer("""{"visits":[{"placeName":"Kraków","date":"2023"}]}"""), MediaType.APPLICATION_JSON))

        assertEquals("2023", adapter.extract("x").visits.single().date)
        server.verify()
    }

    @Test
    fun `unreadable answer and provider failure never leak the pasted text`() {
        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andRespond(withSuccess("not json", MediaType.APPLICATION_JSON))
        val unreadable = assertFailsWith<TravelTextExtractionException> { adapter.extract("passenger Jane Doe") }
        assertTrue("Jane" !in unreadable.message.orEmpty())

        server.reset()
        // A brief overload is retried twice, so the provider is asked three times before giving up.
        repeat(3) {
            server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS))
        }
        val failed = assertFailsWith<TravelTextExtractionException> { adapter.extract("passenger Jane Doe") }
        assertTrue("Jane" !in failed.message.orEmpty())
    }

    @Test
    fun `rejects truncated malformed JSON instead of returning empty travel`() {
        val truncated = mapper.writeValueAsString(
            mapOf(
                "candidates" to listOf(
                    mapOf(
                        "finishReason" to "MAX_TOKENS",
                        "content" to mapOf("parts" to listOf(mapOf("text" to """{"flights":[{"originIata":"WA""")))
                    )
                )
            )
        )
        assertFailsWith<TravelTextExtractionException> {
            GeminiTravelParserAdapter.parse(truncated, mapper)
        }

        server.expect(requestTo("https://gemini.test/v1beta/models/test-model:generateContent"))
            .andRespond(withSuccess(truncated, MediaType.APPLICATION_JSON))
        assertFailsWith<TravelTextExtractionException> { adapter.extract("synthetic note") }
        server.verify()
    }
}
