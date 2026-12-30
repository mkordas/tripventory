package io.tripventory.motion.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.motion.application.MotionExportFactsService
import io.tripventory.shared.domain.motion.MotionFactValidator
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

@RestController
class MotionExportFactsController(
    private val currentUser: CurrentUserProvider,
    private val facts: MotionExportFactsService,
    private val json: ObjectMapper
) {
    @GetMapping("/api/v1/motion/export-facts")
    fun preview(
        @RequestParam(required = false) year: Int?,
        @RequestParam(defaultValue = "en") locale: String,
        @RequestParam(required = false) context: String?,
        @RequestParam(required = false) ref: String?,
    ): ResponseEntity<MotionExportFactsResponse> {
        val resolved = facts.preview(currentUser.requireUserId(), year, locale, context, ref)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            MotionExportFactsResponse(
                json.readTree(MotionFactValidator.canonicalJson(resolved.snapshot)),
                resolved.privacySnapshotHash, resolved.timeZonePolicy, resolved.rulesVersion, resolved.catalogueVersion
            )
        )
    }
}

data class MotionExportFactsResponse(
    val snapshot: JsonNode,
    val privacySnapshotHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String
)
