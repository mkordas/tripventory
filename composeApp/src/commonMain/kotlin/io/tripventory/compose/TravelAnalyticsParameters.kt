package io.tripventory.compose

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.parameter
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest

internal fun HttpRequestBuilder.analyticsParameters(query: TravelAnalyticsPeriodRequest) {
    query.year?.let { parameter("year", it) }
    query.month?.let { parameter("month", it) }
    query.through?.let { parameter("through", it) }
    query.from?.let { parameter("from", it) }
    query.to?.let { parameter("to", it) }
}
