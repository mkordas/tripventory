package io.tripventory.archive.api

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.FirstPartySessionProperties
import io.tripventory.shared.api.AccountErasureResponseDto
import io.tripventory.shared.api.ArchiveValidationResultDto
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.ZoneOffset

@RestController
@RequestMapping("/api/v1/account")
class PersonalArchiveController(
    private val currentUser: CurrentUserProvider,
    private val service: PersonalArchiveService,
    private val sessionPropertiesProvider: ObjectProvider<FirstPartySessionProperties>
) {

    @GetMapping("/export")
    fun exportArchive(
        @RequestParam(name = "format", defaultValue = "json") format: String
    ): ResponseEntity<ByteArray> {
        val userId = currentUser.requireUserId()
        val dateStamp = LocalDate.now(ZoneOffset.UTC).toString()
        val normalized = format.trim().lowercase()
        val headers = HttpHeaders().apply {
            set(HttpHeaders.CACHE_CONTROL, "no-store")
            set(HttpHeaders.PRAGMA, "no-cache")
        }
        return when (normalized) {
            "json" -> {
                val payload = service.exportArchiveJson(userId).toByteArray(Charsets.UTF_8)
                headers.contentType = MediaType.APPLICATION_JSON
                headers.contentDisposition = ContentDisposition.attachment()
                    .filename("tripventory-archive-$dateStamp.json")
                    .build()
                ResponseEntity.ok().headers(headers).body(payload)
            }
            "zip" -> {
                val payload = service.exportArchiveZip(userId)
                headers.contentType = MediaType.parseMediaType("application/zip")
                headers.contentDisposition = ContentDisposition.attachment()
                    .filename("tripventory-archive-$dateStamp.zip")
                    .build()
                ResponseEntity.ok().headers(headers).body(payload)
            }
            else -> throw IllegalArgumentException("Unsupported export format '$format'; expected 'json' or 'zip'.")
        }
    }

    @PostMapping("/archive/validate")
    fun validateArchive(@RequestBody rawJson: String): ArchiveValidationResultDto {
        currentUser.requireUserId()
        return service.validateArchiveJson(rawJson)
    }

    @DeleteMapping
    fun deleteAccount(response: HttpServletResponse): AccountErasureResponseDto {
        val userId = currentUser.requireUserId()
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        response.setHeader(HttpHeaders.PRAGMA, "no-cache")
        val result = service.eraseAccount(userId)
        sessionPropertiesProvider.ifAvailable { props ->
            val clearCookie = ResponseCookie.from(props.cookieName, "")
                .httpOnly(true)
                .secure(props.cookieSecure)
                .path(props.cookiePath)
                .sameSite(props.cookieSameSite)
                .maxAge(0)
                .build()
            response.addHeader(HttpHeaders.SET_COOKIE, clearCookie.toString())
        }
        return result
    }
}
