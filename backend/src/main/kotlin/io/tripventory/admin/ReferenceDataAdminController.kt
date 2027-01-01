package io.tripventory.admin

import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.roaming.MobileCatalogue
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Catalog mutation is restricted to an OIDC token with SCOPE_tripventory.catalogue.write. */
@RestController
@RequestMapping("/api/v1/admin/reference")
@Profile("!local & !geonames-import")
@PreAuthorize("hasAuthority('SCOPE_tripventory.catalogue.write')")
class ReferenceDataAdminController(
    private val audit: io.tripventory.connect.infrastructure.jdbc.JdbcConnectAuditRepository,
    private val airports: OurAirportsImportService,
    private val jdbc: JdbcTemplate,
    private val mobile: MobileCatalogue,
    private val publication: io.tripventory.roaming.MobilePublication,
    private val sync: io.tripventory.roaming.CatalogueSync,
) {
    @org.springframework.web.bind.annotation.GetMapping("/mobile", produces = ["text/html;charset=UTF-8"])
    fun mobilePanel() = org.springframework.http.ResponseEntity.ok()
        .cacheControl(org.springframework.http.CacheControl.noStore())
        .header("Referrer-Policy", "no-referrer")
        .header("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'")
        .body(requireNotNull(javaClass.getResource("/admin/mobile.html")).readText())

    @org.springframework.web.bind.annotation.GetMapping("/mobile-offers")
    fun mobileStatus(): Map<String, Any> {
        val now = java.time.Instant.now().epochSecond
        return mobile.report(now) + ("sources" to sync.status())
    }

    @PostMapping("/mobile-offers/preview")
    fun previewMobileOffers(@Valid @RequestBody request: MobilePreviewRequest): Map<String, Int> =
        try {
            mobile.preview(request.csvText)
        } catch (_: RuntimeException) {
            throw org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid or unapproved mobile offers",
            )
        }

    @PostMapping("/mobile-offers/update")
    fun updateMobileOffers(@Valid @RequestBody request: MobileUpdateRequest): Map<String, String> =
        try {
            val action = request.action.takeIf { it in setOf("publish", "stop", "disable", "rollback") } ?: "invalid"
            audit.record(null, null, "mobile", "catalogue_$action", outcome = "REQUESTED")
            mapOf("state" to publication.update(request.action, request.csvText, request.key)).also {
                audit.record(null, null, "mobile", "catalogue_$action", outcome = "APPLIED")
            }
        } catch (_: IllegalArgumentException) {
            throw org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Publication disabled or unapproved change",
            )
        }

    @org.springframework.beans.factory.annotation.Value("\${tripventory.mobile.campaigns:}")
    private var campaigns: String = ""

    private val ledger by lazy { io.tripventory.roaming.RevenueLedger(jdbc, campaigns.split(',').toSet()) }

    @org.springframework.web.bind.annotation.GetMapping("/affiliate-revenue")
    fun revenueSummary() = ledger.summary()

    @PostMapping("/affiliate-revenue/import")
    @Transactional
    fun importAffiliateRevenue(@Valid @RequestBody request: AffiliatePreviewRequest) =
        try {
            ledger.save(request.csvText, request.columns).also {
                audit.record(null, null, "mobile", "statement_import", outcome = "APPLIED")
            }
        } catch (_: IllegalArgumentException) {
            throw org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid settlement data",
            )
        }

    /** Preview the projected balance including prior statements without writing. */
    @PostMapping("/affiliate-revenue/preview")
    fun previewAffiliateRevenue(@Valid @RequestBody request: AffiliatePreviewRequest) =
        try {
            ledger.preview(request.csvText, request.columns)
        } catch (_: RuntimeException) {
            throw org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid settlement data",
            )
        }

    @PostMapping("/airports/ourairports")
    fun importAirports(@Valid @RequestBody request: AirportReferenceImportRequest) = airports.import(request.csvText)

    /** Applies OurAirports `runways.csv` to already imported airports; returns the number of airports changed. */
    @PostMapping("/airports/ourairports/runways")
    fun importRunways(@Valid @RequestBody request: AirportReferenceImportRequest) = mapOf("updatedAirports" to airports.importRunways(request.csvText))

    @PostMapping("/relationships")
    @Transactional
    fun addRelationship(@Valid @RequestBody request: GeoEntityRelationshipRequest) {
        require(request.parentGeoEntityId != request.childGeoEntityId) { "An entity cannot be related to itself" }
        require(request.relationshipType in setOf("CONTAINS", "PART_OF", "LOCATED_IN")) { "Unsupported canonical relationship type" }
        val bothExist = jdbc.queryForObject(
            "SELECT COUNT(*) = 2 FROM geo_entity WHERE id IN (?, ?)", Boolean::class.java,
            request.parentGeoEntityId, request.childGeoEntityId
        ) ?: false
        require(bothExist) { "Both canonical entities must exist before a relationship is created" }
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, ?, ?) ON CONFLICT (parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) DO NOTHING""".trimIndent(),
            UUID.randomUUID(), request.parentGeoEntityId, request.childGeoEntityId, request.relationshipType, request.sourceCode
        )
    }

    @PutMapping("/visit-propagation-rules")
    @Transactional
    fun setVisitPropagationRule(@Valid @RequestBody request: VisitPropagationRuleRequest) {
        require(request.sourceEntityType in setOf("TERRITORIAL_UNIT", "CITY", "ATTRACTION", "AIRPORT", "TRANSPORT_HUB")) { "Unsupported source entity type" }
        require(request.targetEntityType in setOf("TERRITORIAL_UNIT", "CITY", "ATTRACTION", "AIRPORT", "TRANSPORT_HUB")) { "Unsupported target entity type" }
        require(request.relationshipType in setOf("CONTAINS", "PART_OF", "LOCATED_IN")) { "Unsupported relationship type" }
        require(request.sourceEntityType != request.targetEntityType) { "Visit propagation cannot target the same entity type" }
        jdbc.update(
            """INSERT INTO visit_propagation_rule(id, source_entity_type, target_entity_type, relationship_type, enabled, rule_version)
               VALUES (?, ?, ?, ?, ?, 1)
               ON CONFLICT (source_entity_type, target_entity_type, relationship_type)
               DO UPDATE SET enabled = EXCLUDED.enabled, rule_version = visit_propagation_rule.rule_version + 1""".trimIndent(),
            UUID.randomUUID(), request.sourceEntityType, request.targetEntityType, request.relationshipType, request.enabled
        )
    }
}

data class AirportReferenceImportRequest(@field:NotBlank @field:Size(max = 50_000_000) val csvText: String)
data class GeoEntityRelationshipRequest(
    val parentGeoEntityId: UUID,
    val childGeoEntityId: UUID,
    val relationshipType: String,
    @field:NotBlank @field:Size(max = 80) val sourceCode: String
)
data class VisitPropagationRuleRequest(
    val sourceEntityType: String,
    val targetEntityType: String,
    val relationshipType: String,
    val enabled: Boolean
)

data class AffiliatePreviewRequest(
    @field:NotBlank @field:Size(max = 2_000_000) val csvText: String,
    @field:Size(max = 8) val columns: Map<String, String> = emptyMap(),
)

data class MobilePreviewRequest(@field:NotBlank @field:Size(max = 1_000_000) val csvText: String)

data class MobileUpdateRequest(
    @field:NotBlank val action: String,
    @field:Size(max = 1_000_000) val csvText: String = "",
    @field:Size(max = 128) val key: String = "",
)
