package io.tripventory.publicweb.web

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.demo.isDemoAuthentication
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitSource
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class GuestMergePreviewRequest(
    val selectedMapKeys: List<String> = emptyList(),
    val definition: String = "UN_193",
    val wishlistSlugs: List<String> = emptyList(),
)

data class GuestMergeCommitRequest(
    val clientMutationId: String = "",
    val expectedAccountId: String = "",
    val selectedMapKeys: List<String> = emptyList(),
    val enableManualCountryMarking: Boolean = false,
)

/**
 * Authenticated, transactional Guest -> Account country merge endpoint (R3).
 *
 * - Never permitted anonymously (stays under `anyRequest().authenticated()` in `SecurityConfiguration`).
 * - Rejects demo sessions (`403`) so synthetic demo state can never pollute or imitate real accounts.
 * - Binds every commit to `expectedAccountId` (`409` on account switch, forcing re-confirmation).
 * - Uses deterministic per-`(clientMutationId, mapKey)` idempotency UUIDs through [SyncMutationService]
 *   so retries after a lost HTTP response never create duplicate visit episodes.
 * - Stores undated selections honestly as [VisitDatePrecision.UNKNOWN] with zero fabricated dates;
 *   wishlist slugs are never promoted to visits.
 */
@RestController
@RequestMapping("/api/v1/public/guest-merge")
class PublicGuestMergeController(
    private val currentUser: CurrentUserProvider,
    private val countryCatalog: CountryCatalogService,
    private val syncMutation: SyncMutationService,
    private val publicCatalogue: PublicCatalogueFacade,
) {
    @PostMapping("/preview")
    fun preview(@RequestBody req: GuestMergePreviewRequest): ResponseEntity<Map<String, Any>> {
        if (isDemoAuthentication()) throw ResponseStatusException(HttpStatus.FORBIDDEN, "Demo sessions cannot merge guest state.")
        val userId = currentUser.requireUserId()
        val progress = countryCatalog.progress(userId, "en")
        val byMapKey = progress.countries.associateBy { it.mapKey.uppercase() }

        val toAdd = linkedSetOf<String>()
        val alreadyVisited = linkedSetOf<String>()
        val unknownKeys = linkedSetOf<String>()

        req.selectedMapKeys.take(300).forEach { raw ->
            val resolved = publicCatalogue.resolveCountryToken(raw) ?: raw.trim().uppercase()
            val item = byMapKey[resolved]
            when {
                item == null -> unknownKeys += raw.trim()
                item.visited -> alreadyVisited += item.mapKey
                else -> toAdd += item.mapKey
            }
        }

        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(
                mapOf(
                    "accountId" to userId.toString(),
                    "definition" to req.definition,
                    "toAdd" to toAdd.toList(),
                    "alreadyVisited" to alreadyVisited.toList(),
                    "unknownKeys" to unknownKeys.toList(),
                    "requiresManualCountryOptIn" to (!progress.allowManualCountryMarking && toAdd.isNotEmpty()),
                    "wishlistKeptLocalCount" to req.wishlistSlugs.distinct().size,
                )
            )
    }

    @PostMapping("/commit")
    fun commit(@RequestBody req: GuestMergeCommitRequest): ResponseEntity<Map<String, Any>> {
        if (isDemoAuthentication()) throw ResponseStatusException(HttpStatus.FORBIDDEN, "Demo sessions cannot merge guest state.")
        val userId = currentUser.requireUserId()
        if (req.expectedAccountId.isBlank() || req.expectedAccountId != userId.toString()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(mapOf("error" to "account_mismatch", "accountId" to userId.toString()))
        }
        val baseMutationId = req.clientMutationId.trim().takeIf { it.isNotBlank() }
            ?: return ResponseEntity.badRequest().body(mapOf("error" to "missing_client_mutation_id"))

        var progress = countryCatalog.progress(userId, "en")
        if (!progress.allowManualCountryMarking && req.enableManualCountryMarking) {
            progress = countryCatalog.updateIncludedCategories(
                userId = userId,
                includedCategoryCodes = null,
                countWesternSaharaCityVisits = null,
                acceptLanguage = "en",
                allowManualCountryMarking = true,
            )
        }
        if (!progress.allowManualCountryMarking && req.selectedMapKeys.isNotEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(mapOf("error" to "manual_country_opt_in_required"))
        }

        val byMapKey = progress.countries.associateBy { it.mapKey.uppercase() }
        val committed = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val failed = mutableListOf<String>()

        req.selectedMapKeys.mapNotNull { publicCatalogue.resolveCountryToken(it) }.distinct().take(300).forEach { key ->
            val item = byMapKey[key]
            if (item == null) {
                failed += key
                return@forEach
            }
            if (item.visited) {
                skipped += key
                return@forEach
            }
            val mutationId = UUID.nameUUIDFromBytes("guest-merge:$userId:$baseMutationId:$key".toByteArray(Charsets.UTF_8))
            try {
                syncMutation.apply(
                    userId,
                    SyncMutationCommand(
                        clientMutationId = mutationId,
                        mutationType = "VISIT_CREATE",
                        visit = SyncVisitPayload(
                            geoEntityId = item.geoEntityId,
                            precision = VisitDatePrecision.UNKNOWN,
                            startsOn = null,
                            endsOn = null,
                            notes = null,
                            firstVisitOnly = true,
                            source = VisitSource.MANUAL_USER,
                        ),
                        requireManualVisitFingerprint = true,
                    )
                )
                committed += key
            } catch (_: RuntimeException) {
                failed += key
            }
        }

        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(
                mapOf(
                    "accountId" to userId.toString(),
                    "committedKeys" to committed,
                    "skippedExistingKeys" to skipped,
                    "failedKeys" to failed,
                    "persistedCount" to committed.size,
                )
            )
    }
}
