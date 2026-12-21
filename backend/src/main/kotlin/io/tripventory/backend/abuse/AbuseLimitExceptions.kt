package io.tripventory.backend.abuse

/** Per-user or per-IP allowance exhausted; [retryAfterSeconds] feeds the HTTP `Retry-After` header. */
class TooManyRequestsException(
    val retryAfterSeconds: Long,
    message: String? = null,
) : RuntimeException(message)

/** Global AI parse budget exhausted for the UTC day; parsing stays disabled until the next day. */
class AiParseGlobalLimitException : RuntimeException()