package io.tripventory.geography.application

import tools.jackson.databind.JsonNode
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

class AviationWeatherClient(private val client: RestClient) {
    fun getArray(path: String, station: String): JsonNode? = client.get()
        .uri { builder -> builder.path(path).queryParam("ids", station).queryParam("format", "json").build() }
        .retrieve()
        .body(JsonNode::class.java)
}

@Configuration
class AviationWeatherConfiguration {
    @Bean
    fun aviationWeatherClient(): AviationWeatherClient {
        val requestFactory = org.springframework.http.client.SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(java.time.Duration.ofSeconds(3))
            setReadTimeout(java.time.Duration.ofSeconds(5))
        }
        val restClient = RestClient.builder()
            .baseUrl("https://aviationweather.gov")
            .requestFactory(requestFactory)
            .defaultHeader("User-Agent", "Tripventory airport weather client")
            .defaultHeader("Accept", "application/json")
            .build()
        return AviationWeatherClient(restClient)
    }
}
