package io.tripventory.story.infrastructure.stt

import io.tripventory.story.application.SpeechTranscriber
import io.tripventory.story.application.SpeechTranscriptionException
import io.tripventory.story.application.TranscriptionRequest
import io.tripventory.story.application.TranscriptionResult
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.ObjectMapper
import java.util.Base64

/**
 * Gemini speech-to-text adapter (§7). Server-side API key only; never logs audio or transcript text.
 */
class GeminiSpeechTranscriberAdapter(
    private val client: RestClient,
    override val modelName: String,
    private val objectMapper: ObjectMapper,
    private val retryDelayMs: Long = 600
) : SpeechTranscriber {
    override val providerName: String = "gemini"

    override fun transcribe(request: TranscriptionRequest): TranscriptionResult {
        val base64 = Base64.getEncoder().encodeToString(request.audioBytes)
        val prompt = buildString {
            append("Transcribe the spoken travel story verbatim in the language(s) spoken. Preserve place names, years, and self-corrections. Return plain text only.")
            request.languageHint?.takeIf { it.isNotBlank() }?.let { append(" Primary language hint: ").append(it).append('.') }
        }
        val body = mapOf(
            "contents" to listOf(
                mapOf(
                    "role" to "user",
                    "parts" to listOf(
                        mapOf("inlineData" to mapOf("mimeType" to request.mimeType, "data" to base64)),
                        mapOf("text" to prompt)
                    )
                )
            ),
            "generationConfig" to mapOf("temperature" to 0)
        )
        repeat(3) { attempt ->
            try {
                val raw = client.post().uri("/v1beta/models/{model}:generateContent", modelName)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String::class.java)
                    ?: throw SpeechTranscriptionException("Speech transcription returned an empty response")
                val root = objectMapper.readTree(raw)
                val text = root.path("candidates").path(0).path("content").path("parts")
                    .filter { !it.path("thought").asBoolean(false) }
                    .joinToString("") { it.path("text").asString("") }
                    .trim()
                return TranscriptionResult(text, providerName, modelName)
            } catch (error: RestClientResponseException) {
                val temporary = error.statusCode.value() == 429 || error.statusCode.value() == 503
                if (!temporary || attempt == 2) throw SpeechTranscriptionException("Speech transcription is unavailable right now")
                Thread.sleep(retryDelayMs * (attempt + 1))
            } catch (error: RestClientException) {
                throw SpeechTranscriptionException("Speech transcription is unavailable right now")
            }
        }
        throw SpeechTranscriptionException("Speech transcription is unavailable right now")
    }
}
