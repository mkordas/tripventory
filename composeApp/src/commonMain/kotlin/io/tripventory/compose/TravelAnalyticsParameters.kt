package io.tripventory.compose

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.parameter
import io.tripventory.shared.api.TravelAnalyticsQuery

internal fun HttpRequestBuilder.analyticsParameters(query: TravelAnalyticsQuery) {
    query.year?.let { parameter("year", it) }
    query.month?.let { parameter("month", it) }
    query.through?.let { parameter("through", it) }
    query.from?.let { parameter("from", it) }
    query.to?.let { parameter("to", it) }
    query.timeZone?.let { parameter("timeZone", it) }
    if (query.compare) parameter("compare", true)
}
