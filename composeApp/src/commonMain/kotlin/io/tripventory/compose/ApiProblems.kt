package io.tripventory.compose

import io.tripventory.shared.api.ApiProblemDto
import kotlinx.serialization.json.Json

private val problemJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** A request id is only ever shown and copied as a support code: keep it to a short, plain token. */
private val supportCodePattern = Regex("[A-Za-z0-9-]{1,64}")

/**
 * Maps an error response body to [ApiCallException] (TV-281). Only the problem envelope is surfaced: the localized
 * `detail` plus the server's `reason` when it adds something. Never the transport/exception text (URLs, raw bodies).
 */
fun apiCallException(statusCode: Int, body: String): ApiCallException {
    val problem = runCatching { problemJson.decodeFromString<ApiProblemDto>(body) }.getOrNull()
    return ApiCallException(statusCode, problem?.userMessage().orEmpty(),
        problem?.requestId?.trim()?.takeIf(supportCodePattern::matches), problem?.conflict)
}

/** The text a user sees for a problem: localized `detail`, then the domain `reason` on its own line. */
fun ApiProblemDto.userMessage(): String? {
    val lead = detail?.trim()?.takeIf(String::isNotEmpty)
    val extra = reason?.trim()?.takeIf { it.isNotEmpty() && it != lead }
    return listOfNotNull(lead, extra).joinToString("\n").ifEmpty { null }
}
