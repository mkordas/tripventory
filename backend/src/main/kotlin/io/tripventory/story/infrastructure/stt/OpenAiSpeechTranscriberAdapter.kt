package io.tripventory.story.infrastructure.stt

import io.tripventory.story.application.SpeechTranscriber
import io.tripventory.story.application.SpeechTranscriptionException
import io.tripventory.story.application.TranscriptionRequest
import io.tripventory.story.application.TranscriptionResult
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.ObjectMapper

/**
 * OpenAI speech-to-text adapter (`/v1/audio/transcriptions`, §7).
 * Configurable model (e.g. `gpt-4o-transcribe` or `whisper-1`) without app rebuild; server-side key only;
 * never logs audio or transcript text.
 */
class OpenAiSpeechTranscriberAdapter(
    private val client: RestClient,
    override val modelName: String,
    private val objectMapper: ObjectMapper,
    private val retryDelayMs: Long = 600
) : SpeechTranscriber {
    override val providerName: String = "openai"

    override fun transcribe(request: TranscriptionRequest): TranscriptionResult {
        val ext = extensionFor(request.mimeType)
        val resource = object : ByteArrayResource(request.audioBytes) {
            override fun getFilename(): String = "chunk.$ext"
        }
        val parts = LinkedMultiValueMap<String, Any>().apply {
            add("file", resource)
            add("model", modelName)
            request.languageHint?.takeIf { it.isNotBlank() }?.let { add("language", it.substringBefore('-').lowercase()) }
        }
        repeat(3) { attempt ->
            try {
                val raw = client.post().uri("/v1/audio/transcriptions")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(parts)
                    .retrieve()
                    .body(String::class.java)
                    ?: throw SpeechTranscriptionException("Speech transcription returned an empty response")
                val text = objectMapper.readTree(raw).path("text").asString("").trim()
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

    private fun extensionFor(mimeType: String): String = when (mimeType.lowercase().substringBefore(';').trim()) {
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/mp3", "audio/mpeg" -> "mp3"
        "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
        "audio/ogg" -> "ogg"
        "audio/webm" -> "webm"
        "audio/flac" -> "flac"
        else -> "webm"
    }
}
