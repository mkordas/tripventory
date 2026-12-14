package io.tripventory.geography.api

import io.tripventory.common.NotFoundException
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityDetailRepository
import io.tripventory.geography.infrastructure.jdbc.JdbcMemoryHuntRepository
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.MemoryHuntPageDto
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** `GET /api/v1/entities/{id}`: the Collectible Entity Card read model (TV-235). Read-only; the caller only ever sees their own visits. */
@RestController
@RequestMapping("/api/v1/entities")
class EntityDetailController(
    private val details: JdbcEntityDetailRepository,
    private val memoryHunt: JdbcMemoryHuntRepository,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    fun get(
        @PathVariable id: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): EntityDetailDto = details.find(currentUser.requireUserId(), id, LanguagePreferences.fromAcceptLanguage(acceptLanguage))
        ?: throw NotFoundException("Place not found")

    /** `GET /api/v1/entities/{id}/memory-hunt`: user-invoked, read-only (TV-353). 404 unless the place is a collected country or OD-11 city. */
    @GetMapping("/{id}/memory-hunt")
    @Transactional(readOnly = true)
    fun memoryHunt(
        @PathVariable id: UUID,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "30") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): MemoryHuntPageDto {
        val userId = currentUser.requireUserId()
        val (type, name, countries) = memoryHunt.describe(id) ?: throw NotFoundException("Place not found")
        val collected = memoryHunt.collectedIds(userId)
        if (!memoryHunt.offered(id, type, name, countries) || id !in collected) throw NotFoundException("Memory Hunt is not available here")
        return memoryHunt.page(collected, id, cursor, limit.coerceIn(1, 100), LanguagePreferences.fromAcceptLanguage(acceptLanguage))
    }
}
