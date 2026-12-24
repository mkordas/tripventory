package io.tripventory.intelligence.infrastructure.gemini

import io.tripventory.intelligence.application.TravelTextExtractionException
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/** Parsed structured JSON payload from Gemini with explicit `MAX_TOKENS` truncation detection. */
internal data class GeminiJsonResult(
    val node: JsonNode,
    val truncated: Boolean
)

/**
 * Shared stateless Gemini REST client used by both [GeminiTravelParserAdapter] and
 * [GeminiStoryParserAdapter]. Owns HTTP client setup, retry policy for transient 429/503,
 * thought-part filtering, JSON parsing, and truncation detection without logging user content.
 */
internal class GeminiJsonClient(
    private val client: RestClient,
    private val model: String,
    private val objectMapper: ObjectMapper,
    private val retryDelayMs: Long = 800,
    private val unavailableMessage: String = "The travel parser is unavailable right now"
) {
    fun generateJson(
        systemInstruction: String,
        userParts: List<Map<String, Any>>,
        temperature: Double = 0.0
    ): GeminiJsonResult {
        val request = mapOf(
            "systemInstruction" to mapOf("parts" to listOf(mapOf("text" to systemInstruction))),
            "contents" to listOf(mapOf("role" to "user", "parts" to userParts)),
            "generationConfig" to mapOf("temperature" to temperature, "responseMimeType" to "application/json")
        )
        val body = post(request) ?: throw TravelTextExtractionException("The travel parser returned nothing")
        return parseJson(body, objectMapper)
    }

    /** Retries brief provider overload (429/503); never includes request or response text in errors. */
    private fun post(request: Map<String, Any>): String? {
        repeat(3) { attempt ->
            try {
                return client.post().uri("/v1beta/models/{model}:generateContent", model)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(String::class.java)
            } catch (error: RestClientResponseException) {
                val temporary = error.statusCode.value() == 429 || error.statusCode.value() == 503
                if (!temporary || attempt == 2) throw TravelTextExtractionException(unavailableMessage)
                Thread.sleep(retryDelayMs * (attempt + 1))
            } catch (error: RestClientException) {
                throw TravelTextExtractionException(unavailableMessage)
            }
        }
        return null
    }

    companion object {
        fun buildRestClient(properties: GeminiTravelParserProperties): RestClient {
            val factory = SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(properties.connectTimeout)
                setReadTimeout(properties.readTimeout)
            }
            return RestClient.builder()
                .baseUrl(properties.baseUrl.trimEnd('/'))
                .requestFactory(factory)
                .defaultHeader("x-goog-api-key", properties.apiKey)
                .build()
        }

        fun parseJson(responseBody: String, mapper: ObjectMapper): GeminiJsonResult {
            return try {
                val outer = mapper.readTree(responseBody)
                val candidate = outer.path("candidates").path(0)
                val finishReason = candidate.path("finishReason").asString("").uppercase()
                val truncated = finishReason == "MAX_TOKENS"
                val text = candidate.path("content").path("parts")
                    .filter { !it.path("thought").asBoolean(false) }
                    .joinToString("") { it.path("text").asString("") }
                require(text.isNotBlank())
                val parsed = try {
                    mapper.readTree(text)
                } catch (jsonError: Exception) {
                    if (truncated) mapper.createObjectNode() else throw jsonError
                }
                GeminiJsonResult(parsed, truncated)
            } catch (error: Exception) {
                throw TravelTextExtractionException("The travel parser answer could not be read")
            }
        }
    }
}
