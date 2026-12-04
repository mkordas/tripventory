package io.tripventory.common

class NotFoundException(message: String) : RuntimeException(message)
class UnauthorizedException(message: String) : RuntimeException(message)
class ConflictException(message: String) : RuntimeException(message)
class ServiceUnavailableException(message: String) : RuntimeException(message)
