package io.tripventory.geography.infrastructure.weather

import io.tripventory.geography.application.AviationWeatherClient
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.time.Duration

class NoaaAviationWeatherClient(private val client: RestClient) : AviationWeatherClient {
    override fun getArray(path: String, station: String): JsonNode? = client.get()
        .uri { builder -> builder.path(path).queryParam("ids", station).queryParam("format", "json").build() }
        .retrieve()
        .body(JsonNode::class.java)
}

@Configuration
class AviationWeatherConfiguration {
    @Bean
    fun aviationWeatherClient(): AviationWeatherClient {
        val requestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(Duration.ofSeconds(3))
            setReadTimeout(Duration.ofSeconds(5))
        }
        val restClient = RestClient.builder()
            .baseUrl("https://aviationweather.gov")
            .requestFactory(requestFactory)
            .defaultHeader("User-Agent", "Tripventory airport weather client")
            .defaultHeader("Accept", "application/json")
            .build()
        return NoaaAviationWeatherClient(restClient)
    }
}
