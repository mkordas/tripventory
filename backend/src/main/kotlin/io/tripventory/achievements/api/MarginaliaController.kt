package io.tripventory.achievements.api

import io.tripventory.achievements.application.MarginaliaService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.domain.wrapped.WrappedRange
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class MarginaliaController(private val currentUser: CurrentUserProvider, private val service: MarginaliaService) {
    @GetMapping("/api/v1/achievements/marginalia")
    fun summary(
        @RequestParam params: MultiValueMap<String, String>,
        @RequestHeader(name = "Accept-Language", required = false) language: String?,
    ): ResponseEntity<MarginaliaSummaryDto> {
        val userId = currentUser.requireUserId()
        val range = if (params.isEmpty()) null else {
            require(params.keys == setOf("from", "to")) { "Expected from and to" }
            fun day(key: String) = requireNotNull(params[key]?.singleOrNull()?.takeIf { it.isNotBlank() }) {
                "Expected one local date per bound"
            }
            requireNotNull(WrappedRange.parse(day("from"), day("to"))) { "Invalid date range" }
        }
        val locale = LanguagePreferences.fromAcceptLanguage(language).baseTag
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
            .body(service.summary(userId, range, locale))
    }
}
