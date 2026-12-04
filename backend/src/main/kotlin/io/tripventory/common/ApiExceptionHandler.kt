package io.tripventory.common

import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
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

    private fun problem(status: HttpStatus, detail: String) = ProblemDetail.forStatusAndDetail(status, detail).apply {
        type = URI.create("https://tripventory.app/problems/${status.value()}")
        title = status.reasonPhrase
    }
}
