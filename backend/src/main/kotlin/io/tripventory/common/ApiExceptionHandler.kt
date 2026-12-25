package io.tripventory.common

import io.tripventory.backend.observability.RequestCorrelationFilter
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import io.tripventory.backend.abuse.AiParseGlobalLimitException
import io.tripventory.backend.abuse.TooManyRequestsException
import io.tripventory.story.application.StoryAudioGlobalLimitException
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

/**
 * Shared problem envelope (TV-273, TV-281): `detail` is a short message localized by `Accept-Language` (7 locales),
 * `code` is the stable category, `reason` carries the domain explanation (English) when there is a safe one,
 * and `requestId` is the support code the app shows on screen. Never stack traces or internal text.
 */
@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(NotFoundException::class)
    fun notFound(error: NotFoundException, request: HttpServletRequest?) =
        problem(HttpStatus.NOT_FOUND, ApiErrorCode.NOT_FOUND, request, error.message)

    @ExceptionHandler(ConflictException::class)
    fun conflict(error: ConflictException, request: HttpServletRequest?) =
        problem(HttpStatus.CONFLICT, ApiErrorCode.CONFLICT, request, error.message).apply {
            error.kind?.let { setProperty("conflict", it) }
        }

    @ExceptionHandler(InvalidDocumentException::class)
    fun invalidDocument(error: InvalidDocumentException, request: HttpServletRequest?) =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, ApiErrorCode.VALIDATION, request, error.message).apply {
            setProperty("errors", error.errors)
        }

    @ExceptionHandler(UnauthorizedException::class)
    fun unauthorized(error: UnauthorizedException, request: HttpServletRequest?) =
        problem(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, request, error.message)

    @ExceptionHandler(ForbiddenException::class)
    fun forbidden(error: ForbiddenException, request: HttpServletRequest?): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.FORBIDDEN)
            .cacheControl(CacheControl.noStore())
            .body(problem(HttpStatus.FORBIDDEN, ApiErrorCode.FORBIDDEN, request, error.message))

    @ExceptionHandler(ServiceUnavailableException::class)
    fun unavailable(error: ServiceUnavailableException, request: HttpServletRequest?) =
        problem(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.UNAVAILABLE, request, error.message)

    @ExceptionHandler(TooManyRequestsException::class)
    fun tooManyRequests(error: TooManyRequestsException, request: HttpServletRequest?) =
        tooManyRequests(error.retryAfterSeconds, request, error.message)

    @ExceptionHandler(StoryAudioGlobalLimitException::class)
    fun storyAudioGlobalLimit(error: StoryAudioGlobalLimitException, request: HttpServletRequest?): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .header(HttpHeaders.RETRY_AFTER, error.retryAfterSeconds.coerceAtLeast(1L).toString())
            .body(problem(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.UNAVAILABLE, request, error.message))

    @ExceptionHandler(AiParseGlobalLimitException::class)
    fun aiParseGlobalLimit(request: HttpServletRequest?): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .body(problem(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.AI_PARSE_GLOBAL_LIMIT, request, reason = null))

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(error: IllegalArgumentException, request: HttpServletRequest?) =
        problem(HttpStatus.BAD_REQUEST, ApiErrorCode.BAD_REQUEST, request, error.message?.takeUnless { looksInternal(it) })

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun validation(error: MethodArgumentNotValidException, request: HttpServletRequest?): ProblemDetail {
        val reason = error.bindingResult.fieldErrors.joinToString("; ") { "${it.field}: ${it.defaultMessage}" }
        return problem(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION, request, reason)
    }

    /** Any unexpected failure: stable envelope, no internals leaked; the `requestId` ties it to the logs. */
    @ExceptionHandler(Exception::class)
    fun unexpected(error: Exception, request: HttpServletRequest?): ResponseEntity<ProblemDetail> {
        // Security failures keep their 401/403 handling (filter chain / entry point), never a 500.
        if (error is org.springframework.security.core.AuthenticationException || error is org.springframework.security.access.AccessDeniedException) throw error
        // A client that already hung up: nothing to write, nothing to alarm on.
        if (error is org.springframework.web.context.request.async.AsyncRequestNotUsableException) {
            log.debug("Client disconnected (requestId={})", MDC.get(RequestCorrelationFilter.MDC_KEY))
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build()
        }
        if (error is org.springframework.beans.TypeMismatchException || error is org.springframework.http.converter.HttpMessageNotReadableException) {
            return ResponseEntity.badRequest().body(problem(HttpStatus.BAD_REQUEST, ApiErrorCode.MALFORMED, request, reason = null))
        }
        if (error is ErrorResponse) { // framework 4xx (404, 405, 400 parse errors): keep their status, replace the text with the shared envelope
            val body = problem(error.statusCode, frameworkCode(error.statusCode), request, reason = null)
            return ResponseEntity.status(error.statusCode).headers(error.headers).body(body)
        }
        log.error("Unhandled API error (requestId={})", MDC.get(RequestCorrelationFilter.MDC_KEY), error)
        return ResponseEntity.internalServerError().body(problem(HttpStatus.INTERNAL_SERVER_ERROR, ApiErrorCode.UNEXPECTED, request, reason = null))
    }

    private fun frameworkCode(status: HttpStatusCode): ApiErrorCode = when {
        status.value() == HttpStatus.NOT_FOUND.value() -> ApiErrorCode.NOT_FOUND
        status.value() == HttpStatus.METHOD_NOT_ALLOWED.value() -> ApiErrorCode.METHOD_NOT_ALLOWED
        status.value() == HttpStatus.UNAUTHORIZED.value() -> ApiErrorCode.UNAUTHORIZED
        status.value() == HttpStatus.FORBIDDEN.value() -> ApiErrorCode.FORBIDDEN
        status.value() == 413 -> ApiErrorCode.PAYLOAD_TOO_LARGE
        status.value() == HttpStatus.UNSUPPORTED_MEDIA_TYPE.value() -> ApiErrorCode.UNSUPPORTED_MEDIA_TYPE
        status.value() == HttpStatus.TOO_MANY_REQUESTS.value() -> ApiErrorCode.TOO_MANY_REQUESTS
        status.value() == HttpStatus.CONFLICT.value() -> ApiErrorCode.CONFLICT
        status.value() == HttpStatus.SERVICE_UNAVAILABLE.value() -> ApiErrorCode.UNAVAILABLE
        status.is5xxServerError -> ApiErrorCode.UNEXPECTED
        else -> ApiErrorCode.BAD_REQUEST
    }

    fun tooManyRequests(
        retryAfterSeconds: Long,
        request: HttpServletRequest?,
        reason: String?,
    ): ResponseEntity<ProblemDetail> {
        val body = problem(HttpStatus.TOO_MANY_REQUESTS, ApiErrorCode.TOO_MANY_REQUESTS, request, reason)
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .header(HttpHeaders.RETRY_AFTER, retryAfterSeconds.coerceAtLeast(1L).toString())
            .body(body)
    }

    private fun problem(status: HttpStatusCode, code: ApiErrorCode, request: HttpServletRequest?, reason: String?) =
        ProblemDetail.forStatusAndDetail(status, ApiErrorMessages.message(code, request?.getHeader(HttpHeaders.ACCEPT_LANGUAGE))).apply {
            type = URI.create("https://tripventory.app/problems/${status.value()}")
            title = HttpStatus.resolve(status.value())?.reasonPhrase ?: "Error"
            setProperty("code", code.key)
            reason?.trim()?.takeIf(String::isNotEmpty)?.let { setProperty("reason", it) }
            // Same value as the X-Request-Id response header, so a user can quote it in a support report.
            MDC.get(RequestCorrelationFilter.MDC_KEY)?.let { setProperty("requestId", it) }
        }

    private companion object {
        val log = LoggerFactory.getLogger(ApiExceptionHandler::class.java)

        /** Library/JVM argument failures (enum lookups, UUID parsing, bare `require`) name internals, not a fix. */
        private val internalMarkers = Regex("""\b(?:java|javax|jakarta|kotlin|kotlinx|org\.springframework|io\.tripventory)\.[a-z]|^No enum constant|^Invalid UUID string|^Failed requirement""")

        fun looksInternal(message: String): Boolean = internalMarkers.containsMatchIn(message)
    }
}
