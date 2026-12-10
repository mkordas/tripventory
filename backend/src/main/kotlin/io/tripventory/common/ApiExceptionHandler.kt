package io.tripventory.common

import io.tripventory.backend.observability.RequestCorrelationFilter
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(NotFoundException::class)
    fun notFound(error: NotFoundException) = problem(HttpStatus.NOT_FOUND, error.message ?: "Resource not found")

    @ExceptionHandler(ConflictException::class)
    fun conflict(error: ConflictException) = problem(HttpStatus.CONFLICT, error.message ?: "Conflict")

    @ExceptionHandler(UnauthorizedException::class)
    fun unauthorized(error: UnauthorizedException) = problem(HttpStatus.UNAUTHORIZED, error.message ?: "Authentication required")

    @ExceptionHandler(ServiceUnavailableException::class)
    fun unavailable(error: ServiceUnavailableException) = problem(HttpStatus.SERVICE_UNAVAILABLE, error.message ?: "Service unavailable")

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(error: IllegalArgumentException) = problem(HttpStatus.BAD_REQUEST, error.message ?: "Invalid request")

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun validation(error: MethodArgumentNotValidException): ProblemDetail {
        val detail = error.bindingResult.fieldErrors.joinToString("; ") { "${it.field}: ${it.defaultMessage}" }
        return problem(HttpStatus.BAD_REQUEST, detail.ifBlank { "Request validation failed" })
    }

    /** Any unexpected failure: stable envelope, no internals leaked; the `requestId` ties it to the logs. */
    @ExceptionHandler(Exception::class)
    fun unexpected(error: Exception): ResponseEntity<ProblemDetail> {
        // Security failures keep their 401/403 handling (filter chain / entry point), never a 500.
        if (error is org.springframework.security.core.AuthenticationException || error is org.springframework.security.access.AccessDeniedException) throw error
        // A client that already hung up: nothing to write, nothing to alarm on.
        if (error is org.springframework.web.context.request.async.AsyncRequestNotUsableException) {
            log.debug("Client disconnected (requestId={})", MDC.get(RequestCorrelationFilter.MDC_KEY))
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build()
        }
        if (error is org.springframework.beans.TypeMismatchException || error is org.springframework.http.converter.HttpMessageNotReadableException) {
            return ResponseEntity.badRequest().body(problem(HttpStatus.BAD_REQUEST, "Malformed request"))
        }
        if (error is ErrorResponse) { // framework 4xx (404, 405, 400 parse errors): keep their status, add the shared envelope fields
            val body = error.body.apply { MDC.get(RequestCorrelationFilter.MDC_KEY)?.let { setProperty("requestId", it) } }
            return ResponseEntity.status(error.statusCode).body(body)
        }
        log.error("Unhandled API error (requestId={})", MDC.get(RequestCorrelationFilter.MDC_KEY), error)
        return ResponseEntity.internalServerError().body(problem(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error"))
    }

    private fun problem(status: HttpStatus, detail: String) = ProblemDetail.forStatusAndDetail(status, detail).apply {
        type = URI.create("https://tripventory.app/problems/${status.value()}")
        title = status.reasonPhrase
        // Same value as the X-Request-Id response header, so a user can quote it in a support report.
        MDC.get(RequestCorrelationFilter.MDC_KEY)?.let { setProperty("requestId", it) }
    }

    private companion object {
        val log = LoggerFactory.getLogger(ApiExceptionHandler::class.java)
    }
}
