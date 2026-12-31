package io.tripventory.connect.api

import io.tripventory.connect.application.ConnectConsentService
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class ConnectConsentController(private val consent: ConnectConsentService) {
    @PostMapping("/api/v1/connect/consent", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun decide(@RequestBody body: Map<String, String>): ResponseEntity<Map<String, String>> {
        val auth = SecurityContextHolder.getContext().authentication as? FirstPartySessionAuthenticationToken
        if (auth == null || !auth.isAuthenticated || !consent.enabled()) {
            throw ConnectOAuthException("unauthorized", "Sign in to Tripventory", 401)
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            consent.review(auth.sessionPrincipal, body["handle"].orEmpty(), body["action"].orEmpty())
        )
    }

    @ExceptionHandler(ConnectOAuthException::class)
    fun invalid(ex: ConnectOAuthException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(ex.status).cacheControl(CacheControl.noStore()).body(mapOf("error" to ex.error))
}
