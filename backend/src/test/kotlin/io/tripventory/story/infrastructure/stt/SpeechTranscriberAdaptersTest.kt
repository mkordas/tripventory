package io.tripventory.story.infrastructure.stt

import io.tripventory.story.application.SpeechTranscriptionException
import io.tripventory.story.application.TranscriptionRequest
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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
import tools.jackson.databind.ObjectMapper

class SpeechTranscriberAdaptersTest {
    private val mapper = ObjectMapper()

    @Test
    fun geminiAdapterSendsInlineAudioAndSkipsThoughtParts() {
        val builder = RestClient.builder().baseUrl("https://gemini.example")
        val server = MockRestServiceServer.bindTo(builder).build()
        val adapter = GeminiSpeechTranscriberAdapter(builder.build(), "gemini-2.5-flash", mapper, retryDelayMs = 1)
        val envelope = mapper.writeValueAsString(
            mapOf(
                "candidates" to listOf(
                    mapOf(
                        "content" to mapOf(
                            "parts" to listOf(
                                mapOf("thought" to true, "text" to "internal reasoning"),
                                mapOf("text" to "  In 1994 I visited Siena and Assisi.  ")
                            )
                        )
                    )
                )
            )
        )
        server.expect(requestTo("https://gemini.example/v1beta/models/gemini-2.5-flash:generateContent"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().string(containsString("audio/webm")))
            .andExpect(content().string(containsString("pl-PL")))
            .andRespond(withSuccess(envelope, MediaType.APPLICATION_JSON))

        val result = adapter.transcribe(TranscriptionRequest(mimeType = "audio/webm", audioBytes = byteArrayOf(1, 2, 3), languageHint = "pl-PL"))
        server.verify()
        assertEquals("gemini", result.provider)
        assertEquals("gemini-2.5-flash", result.model)
        assertEquals("In 1994 I visited Siena and Assisi.", result.transcript)
    }

    @Test
    fun openAiAdapterUploadsMultipartAndRespectsModelOverride() {
        val builder = RestClient.builder().baseUrl("https://openai.example")
        val server = MockRestServiceServer.bindTo(builder).build()
        val adapter = OpenAiSpeechTranscriberAdapter(builder.build(), "gpt-4o-transcribe", mapper, retryDelayMs = 1)

        server.expect(requestTo("https://openai.example/v1/audio/transcriptions"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
            .andRespond(withSuccess("""{"text":"Pojechałem do Sieny i Asyżu."}""", MediaType.APPLICATION_JSON))

        val result = adapter.transcribe(TranscriptionRequest(mimeType = "audio/mp4", audioBytes = byteArrayOf(10, 20, 30), languageHint = "pl-PL"))
        server.verify()
        assertEquals("openai", result.provider)
        assertEquals("gpt-4o-transcribe", result.model)
        assertEquals("Pojechałem do Sieny i Asyżu.", result.transcript)
    }

    @Test
    fun openAiAdapterMapsPersistentErrorsToDomainException() {
        val builder = RestClient.builder().baseUrl("https://openai.example")
        val server = MockRestServiceServer.bindTo(builder).build()
        val adapter = OpenAiSpeechTranscriberAdapter(builder.build(), "whisper-1", mapper, retryDelayMs = 1)

        server.expect(requestTo("https://openai.example/v1/audio/transcriptions"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR))

        assertThrows(SpeechTranscriptionException::class.java) {
            adapter.transcribe(TranscriptionRequest(mimeType = "audio/webm", audioBytes = byteArrayOf(1), languageHint = null))
        }
        server.verify()
    }
}
