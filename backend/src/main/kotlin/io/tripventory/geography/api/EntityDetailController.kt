package io.tripventory.geography.api

import io.tripventory.common.NotFoundException
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityDetailRepository
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.EntityDetailDto
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** `GET /api/v1/entities/{id}`: the Collectible Entity Card read model (TV-235). Read-only; the caller only ever sees their own visits. */
@RestController
@RequestMapping("/api/v1/entities")
class EntityDetailController(private val details: JdbcEntityDetailRepository, private val currentUser: CurrentUserProvider) {
    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    fun get(
        @PathVariable id: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): EntityDetailDto = details.find(currentUser.requireUserId(), id, LanguagePreferences.fromAcceptLanguage(acceptLanguage))
        ?: throw NotFoundException("Place not found")
}
