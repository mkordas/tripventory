package io.tripventory.common

class NotFoundException(message: String) : RuntimeException(message)
class UnauthorizedException(message: String) : RuntimeException(message)
class ForbiddenException(message: String) : RuntimeException(message)
/** [kind] is an optional stable key for clients that react differently to different conflicts. */
class ConflictException(message: String, val kind: String? = null) : RuntimeException(message)

/** A submitted document that is readable but breaks its own rules: HTTP 422 with one entry per problem. */
class InvalidDocumentException(message: String, val errors: List<Issue>) : RuntimeException(message) {
    data class Issue(val path: String, val code: String)
}
class ServiceUnavailableException(message: String) : RuntimeException(message)
