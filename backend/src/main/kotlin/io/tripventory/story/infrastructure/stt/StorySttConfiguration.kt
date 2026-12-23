package io.tripventory.story.infrastructure.stt

import io.tripventory.intelligence.infrastructure.gemini.GeminiTravelParserProperties
import io.tripventory.story.application.SpeechTranscriber
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.ObjectMapper
import java.time.Duration

@ConfigurationProperties("tripventory.intelligence.stt")
data class StorySttProperties(
    /** `gemini`, `openai`, or `none`. No silent fallback to a materially worse provider. */
    var provider: String = "gemini",
    var model: String = "",
    var openAiBaseUrl: String = "https://api.openai.com",
    var openAiApiKey: String = "",
    var connectTimeout: Duration = Duration.ofSeconds(5),
    var readTimeout: Duration = Duration.ofSeconds(60)
)

@Configuration
@EnableConfigurationProperties(StorySttProperties::class)
@Profile("!geonames-import")
class StorySttConfiguration {
    @Bean
    @ConditionalOnExpression(
        "'\${tripventory.intelligence.stt.provider:gemini}'.trim().equalsIgnoreCase('openai') " +
            "and '\${tripventory.intelligence.stt.open-ai-api-key:}'.trim().length() > 0 " +
            "and !\${tripventory.local.story-fixture:false}"
    )
    fun openAiSpeechTranscriber(
        stt: StorySttProperties,
        objectMapper: ObjectMapper
    ): SpeechTranscriber {
        val factory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(stt.connectTimeout)
            setReadTimeout(stt.readTimeout)
        }
        val client = RestClient.builder()
            .baseUrl(stt.openAiBaseUrl.trimEnd('/'))
            .requestFactory(factory)
            .defaultHeader("Authorization", "Bearer ${stt.openAiApiKey}")
            .build()
        return OpenAiSpeechTranscriberAdapter(client, stt.model.ifBlank { "gpt-4o-transcribe" }, objectMapper)
    }

    @Bean
    @ConditionalOnExpression(
        "'\${tripventory.intelligence.stt.provider:gemini}'.trim().equalsIgnoreCase('gemini') " +
            "and \${tripventory.intelligence.gemini.enabled:false} " +
            "and '\${tripventory.intelligence.gemini.api-key:}'.trim().length() > 0 " +
            "and !\${tripventory.local.story-fixture:false}"
    )
    fun geminiSpeechTranscriber(
        stt: StorySttProperties,
        gemini: GeminiTravelParserProperties,
        objectMapper: ObjectMapper
    ): SpeechTranscriber {
        val factory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(stt.connectTimeout)
            setReadTimeout(stt.readTimeout)
        }
        val client = RestClient.builder()
            .baseUrl(gemini.baseUrl.trimEnd('/'))
            .requestFactory(factory)
            .defaultHeader("x-goog-api-key", gemini.apiKey)
            .build()
        return GeminiSpeechTranscriberAdapter(client, stt.model.ifBlank { gemini.model }, objectMapper)
    }
}
