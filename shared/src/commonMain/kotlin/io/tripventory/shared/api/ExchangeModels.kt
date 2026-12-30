package io.tripventory.shared.api

import kotlinx.serialization.Serializable

@Serializable
data class ExchangeFile(val name: String, val base64: String, val mime: String = "application/octet-stream")

@Serializable
data class ExchangePreview(val journeys: List<StoryJourneyDraftDto>, val operationId: String)
