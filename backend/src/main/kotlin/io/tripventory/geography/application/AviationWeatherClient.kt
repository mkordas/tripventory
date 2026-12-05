package io.tripventory.geography.application

import tools.jackson.databind.JsonNode

fun interface AviationWeatherClient {
    fun getArray(path: String, station: String): JsonNode?
}
