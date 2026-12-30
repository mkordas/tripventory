package io.tripventory.publicweb.web

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.explore.application.ExploreService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.demo.isDemoAuthentication
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicPlace
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitSource
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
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
    val wishlistSlugs: List<String> = emptyList(),
    val enableManualCountryMarking: Boolean = false,
)

data class MergeCountryItem(
    val mapKey: String,
    val nameEn: String,
    val namePl: String,
)

data class MergeWishlistItem(
    val slug: String,
    val placeId: String,
    val nameEn: String,
    val namePl: String,
    val alreadyVisited: Boolean = false,
)

data class MergeFailureItem(
    val item: String,
    val reason: String,
)

/**
 * Authenticated, durable Guest -> Account merge endpoint for countries AND wishlist (A1/A2).
 *
 * - Never permitted anonymously (stays under `anyRequest().authenticated()` in `SecurityConfiguration`).
 * - Rejects demo sessions (`403`) so synthetic demo state can never pollute real accounts.
 * - Binds every commit to `expectedAccountId` (`409 account_mismatch` on account switch).
 * - Requires explicit opt-in (`409 manual_country_opt_in_required`) before creating undated country visits.
 * - Rejects oversized payloads explicitly (`400 payload_limit_exceeded`) instead of truncating silently.
 * - Never silently discards unsupported records; returns per-item diffs and honest `ok | partial | failed` status.
 * - Uses deterministic per-item idempotency UUIDs through [SyncMutationService] and [ExploreService].
 * - Never invents dates or promotes wishlist items to visits.
 */
@RestController
@RequestMapping("/api/v1/public/guest-merge")
class PublicGuestMergeController(
    private val currentUser: CurrentUserProvider,
    private val countryCatalog: CountryCatalogService,
    private val syncMutation: SyncMutationService,
    private val publicCatalogue: PublicCatalogueFacade,
    private val exploreServiceProvider: ObjectProvider<ExploreService>? = null,
    private val jdbcProvider: ObjectProvider<JdbcTemplate>? = null,
    private val placeIdResolver: ((PublicPlace) -> UUID?)? = null,
) {
    companion object {
        const val MAX_COUNTRIES_PER_REQUEST = 300
        const val MAX_WISHLIST_PER_REQUEST = 300
        private val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }

    @PostMapping("/preview")
    fun preview(@RequestBody req: GuestMergePreviewRequest): ResponseEntity<Map<String, Any>> {
        if (isDemoAuthentication()) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Demo sessions cannot merge guest state.")
        }
        val limitError = validateLimits(req.selectedMapKeys, req.wishlistSlugs)
        if (limitError != null) return limitError

        val userId = currentUser.requireUserId()
        val progress = countryCatalog.progress(userId, "en")
        val byMapKey = progress.countries.associateBy { it.mapKey.uppercase() }

        val countriesToAdd = linkedMapOf<String, MergeCountryItem>()
        val countriesAlreadyVisited = linkedMapOf<String, MergeCountryItem>()
        val countriesUnsupported = linkedSetOf<String>()

        req.selectedMapKeys.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            val resolved = publicCatalogue.resolveCountryToken(trimmed)
            val catalogCountry = resolved?.let { publicCatalogue.countriesByKey[it] }
            val item = resolved?.let { byMapKey[it] }
            when {
                resolved == null || item == null -> countriesUnsupported += trimmed
                item.visited -> countriesAlreadyVisited[item.mapKey] = MergeCountryItem(
                    mapKey = item.mapKey,
                    nameEn = catalogCountry?.nameEn ?: item.mapKey,
                    namePl = catalogCountry?.namePl ?: catalogCountry?.nameEn ?: item.mapKey,
                )
                else -> countriesToAdd[item.mapKey] = MergeCountryItem(
                    mapKey = item.mapKey,
                    nameEn = catalogCountry?.nameEn ?: item.mapKey,
                    namePl = catalogCountry?.namePl ?: catalogCountry?.nameEn ?: item.mapKey,
                )
            }
        }

        val exploreService = exploreServiceProvider?.ifAvailable
        val exploreById = try {
            exploreService?.state(userId)?.places?.associateBy { it.geoEntityId.lowercase() }.orEmpty()
        } catch (_: RuntimeException) {
            emptyMap()
        }

        val wishlistToAdd = linkedMapOf<String, MergeWishlistItem>()
        val wishlistAlreadyWanted = linkedMapOf<String, MergeWishlistItem>()
        val wishlistUnsupported = linkedSetOf<String>()

        req.wishlistSlugs.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            val place = resolvePlace(trimmed)
            val placeUuid = place?.let { resolvePlaceUuid(it) }
            if (place == null || placeUuid == null) {
                wishlistUnsupported += trimmed
                return@forEach
            }
            val state = exploreById[placeUuid.toString().lowercase()]
            val isWanted = state?.currentIntent != null
            val isVisited = state != null && (state.status == ExplorePlaceStatus.INKED || state.status == ExplorePlaceStatus.GO_AGAIN || state.evidenceCount > 0)
            val dto = MergeWishlistItem(
                slug = place.slug,
                placeId = placeUuid.toString(),
                nameEn = place.nameEn,
                namePl = place.namePl ?: place.nameEn,
                alreadyVisited = isVisited,
            )
            if (isWanted) wishlistAlreadyWanted[place.slug] = dto
            else wishlistToAdd[place.slug] = dto
        }

        return privateJson(HttpStatus.OK, mapOf(
            "accountId" to userId.toString(),
            "definition" to req.definition,
            "countriesToAdd" to countriesToAdd.values.toList(),
            "countriesAlreadyVisited" to countriesAlreadyVisited.values.toList(),
            "countriesUnsupported" to countriesUnsupported.toList(),
            "wishlistToAdd" to wishlistToAdd.values.toList(),
            "wishlistAlreadyWanted" to wishlistAlreadyWanted.values.toList(),
            "wishlistUnsupported" to wishlistUnsupported.toList(),
            // Backward-compatible summary fields for any existing reader
            "toAdd" to countriesToAdd.keys.toList(),
            "alreadyVisited" to countriesAlreadyVisited.keys.toList(),
            "unknownKeys" to countriesUnsupported.toList(),
            "requiresManualCountryOptIn" to (!progress.allowManualCountryMarking && countriesToAdd.isNotEmpty()),
            "wishlistAvailable" to (exploreService != null),
        ))
    }

    @PostMapping("/commit")
    fun commit(@RequestBody req: GuestMergeCommitRequest): ResponseEntity<Map<String, Any>> {
        if (isDemoAuthentication()) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Demo sessions cannot merge guest state.")
        }
        val limitError = validateLimits(req.selectedMapKeys, req.wishlistSlugs)
        if (limitError != null) return limitError

        val userId = currentUser.requireUserId()
        if (req.expectedAccountId.isBlank() || req.expectedAccountId != userId.toString()) {
            return privateJson(HttpStatus.CONFLICT, mapOf("error" to "account_mismatch"))
        }
        val baseMutationId = req.clientMutationId.trim().takeIf { it.isNotBlank() && it.length <= 128 }
            ?: return privateJson(HttpStatus.BAD_REQUEST, mapOf("error" to "missing_client_mutation_id"))

        val cleanCountryTokens = req.selectedMapKeys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanWishlistTokens = req.wishlistSlugs.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        var progress = countryCatalog.progress(userId, "en")
        val byMapKey = progress.countries.associateBy { it.mapKey.uppercase() }
        val needsCountryWrite = cleanCountryTokens.any { raw ->
            val resolved = publicCatalogue.resolveCountryToken(raw)
            val item = resolved?.let { byMapKey[it] }
            item != null && !item.visited
        }

        if (needsCountryWrite && !progress.allowManualCountryMarking && req.enableManualCountryMarking) {
            progress = countryCatalog.updateIncludedCategories(
                userId = userId,
                includedCategoryCodes = null,
                countWesternSaharaCityVisits = null,
                acceptLanguage = "en",
                allowManualCountryMarking = true,
            )
        }
        if (needsCountryWrite && !progress.allowManualCountryMarking) {
            return privateJson(HttpStatus.CONFLICT, mapOf("error" to "manual_country_opt_in_required"))
        }

        val updatedByMapKey = progress.countries.associateBy { it.mapKey.uppercase() }
        val committedCountries = mutableListOf<String>()
        val skippedExistingCountries = mutableListOf<String>()
        val failedCountries = mutableListOf<MergeFailureItem>()

        val seenCountryKeys = mutableSetOf<String>()
        cleanCountryTokens.forEach { raw ->
            val resolved = publicCatalogue.resolveCountryToken(raw)
            if (resolved == null) {
                failedCountries += MergeFailureItem(raw, "unknown_country")
                return@forEach
            }
            if (!seenCountryKeys.add(resolved)) return@forEach
            val item = updatedByMapKey[resolved]
            if (item == null) {
                failedCountries += MergeFailureItem(raw, "unknown_country")
                return@forEach
            }
            if (item.visited) {
                skippedExistingCountries += item.mapKey
                return@forEach
            }
            val mutationId = UUID.nameUUIDFromBytes("guest-merge:country:$userId:$baseMutationId:$resolved".toByteArray(Charsets.UTF_8))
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
                            firstVisitOnly = false,
                            source = VisitSource.MANUAL_USER,
                        ),
                        requireManualVisitFingerprint = true,
                    )
                )
                committedCountries += item.mapKey
            } catch (_: RuntimeException) {
                failedCountries += MergeFailureItem(item.mapKey, "persist_failed")
            }
        }

        // Re-read country progress only if we attempted writes to verify outcome honestly.
        val verifiedCommittedCountries = if (committedCountries.isNotEmpty()) {
            val verified = try {
                countryCatalog.progress(userId, "en").countries.associateBy { it.mapKey.uppercase() }
            } catch (_: RuntimeException) {
                null
            }
            if (verified == null) {
                committedCountries.toList()
            } else {
                val actuallyPersisted = mutableListOf<String>()
                committedCountries.forEach { key ->
                    if (verified[key]?.visited == true) actuallyPersisted += key
                    else failedCountries += MergeFailureItem(key, "verification_failed")
                }
                actuallyPersisted
            }
        } else {
            emptyList()
        }

        val committedWishlist = mutableListOf<String>()
        val skippedExistingWishlist = mutableListOf<String>()
        val failedWishlist = mutableListOf<MergeFailureItem>()

        if (cleanWishlistTokens.isNotEmpty()) {
            val exploreService = exploreServiceProvider?.ifAvailable
            if (exploreService == null) {
                cleanWishlistTokens.forEach { raw ->
                    failedWishlist += MergeFailureItem(raw, "wishlist_service_unavailable")
                }
            } else {
                val exploreById = try {
                    exploreService.state(userId).places.associateBy { it.geoEntityId.lowercase() }
                } catch (_: RuntimeException) {
                    null
                }
                val seenSlugs = mutableSetOf<String>()
                cleanWishlistTokens.forEach { raw ->
                    val place = resolvePlace(raw)
                    val placeUuid = place?.let { resolvePlaceUuid(it) }
                    if (place == null || placeUuid == null) {
                        failedWishlist += MergeFailureItem(raw, "unknown_place")
                        return@forEach
                    }
                    if (!seenSlugs.add(place.slug)) return@forEach
                    val existing = exploreById?.get(placeUuid.toString().lowercase())
                    if (existing?.currentIntent != null) {
                        skippedExistingWishlist += place.slug
                        return@forEach
                    }
                    val expectedRev = existing?.intentRevision ?: "0"
                    val opId = UUID.nameUUIDFromBytes(
                        "guest-merge:want:$userId:$baseMutationId:$placeUuid".toByteArray(Charsets.UTF_8)
                    ).toString()
                    try {
                        val result = exploreService.mutate(
                            userId = userId,
                            placeId = placeUuid,
                            command = WantMutationDto(
                                operationId = opId,
                                expectedIntentRevision = expectedRev,
                                action = WantAction.SET,
                            ),
                            includeUndoContext = true,
                        )
                        if (result.appliedIntent?.currentIntent != null || result.intentRevision != expectedRev) {
                            committedWishlist += place.slug
                        } else {
                            failedWishlist += MergeFailureItem(place.slug, "verification_failed")
                        }
                    } catch (_: RuntimeException) {
                        failedWishlist += MergeFailureItem(place.slug, "persist_failed")
                    }
                }
            }
        }

        val totalSucceeded = verifiedCommittedCountries.size + skippedExistingCountries.size +
            committedWishlist.size + skippedExistingWishlist.size
        val totalFailed = failedCountries.size + failedWishlist.size
        val status = when {
            totalFailed == 0 -> "ok"
            totalSucceeded > 0 -> "partial"
            else -> "failed"
        }

        return privateJson(HttpStatus.OK, mapOf(
            "status" to status,
            "committedCountries" to verifiedCommittedCountries,
            "skippedExistingCountries" to skippedExistingCountries,
            "failedCountries" to failedCountries,
            "committedWishlist" to committedWishlist,
            "skippedExistingWishlist" to skippedExistingWishlist,
            "failedWishlist" to failedWishlist,
            // Backward-compatible keys
            "committedKeys" to verifiedCommittedCountries,
            "skippedExistingKeys" to skippedExistingCountries,
            "failedKeys" to failedCountries.map { it.item },
            "persistedCount" to (verifiedCommittedCountries.size + committedWishlist.size),
            "persistedCountryCount" to verifiedCommittedCountries.size,
            "persistedWishlistCount" to committedWishlist.size,
        ))
    }

    private fun validateLimits(countries: List<String>, wishlist: List<String>): ResponseEntity<Map<String, Any>>? {
        if (countries.size > MAX_COUNTRIES_PER_REQUEST || wishlist.size > MAX_WISHLIST_PER_REQUEST) {
            return privateJson(HttpStatus.BAD_REQUEST, mapOf(
                "error" to "payload_limit_exceeded",
                "maxCountries" to MAX_COUNTRIES_PER_REQUEST,
                "maxWishlist" to MAX_WISHLIST_PER_REQUEST,
                "receivedCountries" to countries.size,
                "receivedWishlist" to wishlist.size,
            ))
        }
        return null
    }

    private fun resolvePlace(raw: String): PublicPlace? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        publicCatalogue.placesBySlug[clean]?.let { return it }
        publicCatalogue.placesBySlug[clean.lowercase()]?.let { return it }
        val folded = clean.lowercase()
        return publicCatalogue.places.firstOrNull {
            it.slug.equals(folded, ignoreCase = true) ||
                it.nameEn.equals(folded, ignoreCase = true) ||
                it.namePl?.equals(folded, ignoreCase = true) == true
        }
    }

    private fun resolvePlaceUuid(place: PublicPlace): UUID? {
        if (placeIdResolver != null) return placeIdResolver.invoke(place)
        val jdbc = jdbcProvider?.ifAvailable ?: return null
        val byExternal = runCatching {
            jdbc.query(
                """SELECT geo_entity_id FROM geo_entity_external_id
                   WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id IN (?, ?)
                   LIMIT 1""",
                { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
                place.key,
                place.slug,
            ).firstOrNull()
        }.getOrNull()
        if (byExternal != null) return byExternal
        val byCatalog = runCatching {
            jdbc.query(
                "SELECT geo_entity_id FROM sight_catalog_entry WHERE slug = ? AND active LIMIT 1",
                { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
                place.slug,
            ).firstOrNull()
        }.getOrNull()
        if (byCatalog != null) return byCatalog
        if (UUID_PATTERN.matches(place.slug)) {
            return runCatching { UUID.fromString(place.slug) }.getOrNull()
        }
        return null
    }

    private fun privateJson(status: HttpStatus, body: Map<String, Any>): ResponseEntity<Map<String, Any>> =
        ResponseEntity.status(status)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("Referrer-Policy", "no-referrer")
            .header("X-Robots-Tag", "noindex, nofollow")
            .body(body)
}
