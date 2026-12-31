package io.tripventory.publicweb

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryItem
import io.tripventory.countries.application.CountryProgress
import io.tripventory.explore.application.ExploreService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.web.GuestMergeCommitRequest
import io.tripventory.publicweb.web.GuestMergePreviewRequest
import io.tripventory.publicweb.web.PublicGuestMergeController
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.visits.domain.VisitDatePrecision
import org.mockito.Mockito
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.http.HttpStatus
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicGuestMergeControllerTest {
    private val userId = UUID.fromString("00000000-0000-0000-0000-000000000123")
    private val polId = UUID.fromString("00000000-0000-0000-0000-000000000201")
    private val itaId = UUID.fromString("00000000-0000-0000-0000-000000000202")
    private val placeColosseumId = UUID.fromString("00000000-0000-0000-0000-000000000301")
    private val placeExistingId = UUID.fromString("00000000-0000-0000-0000-000000000302")
    private val catalogue = PublicCatalogueFacade(PublicWorldMapGeometry())

    private fun progress(allowManual: Boolean, polVisited: Boolean = true, itaVisited: Boolean = false): CountryProgress = CountryProgress(
        visitedCount = (if (polVisited) 1 else 0) + (if (itaVisited) 1 else 0),
        categoryProgress = emptyList(),
        countries = listOf(
            CountryItem(polId, "Poland", "PL", "POL", "POL", "🇵🇱", null, null, null, listOf("UN_193"), polVisited, null),
            CountryItem(itaId, "Italy", "IT", "ITA", "ITA", "🇮🇹", null, null, null, listOf("UN_193"), itaVisited, null),
        ),
        countWesternSaharaCityVisits = false,
        allowManualCountryMarking = allowManual,
    )

    private fun exploreProvider(service: ExploreService): ObjectProvider<ExploreService> =
        DefaultListableBeanFactory().apply {
            registerSingleton("exploreService", service)
        }.getBeanProvider(ExploreService::class.java)

    @Test
    fun `preview separates countries and wishlist diffs and rejects oversized payloads`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val sync = Mockito.mock(SyncMutationService::class.java)
        val explore = Mockito.mock(ExploreService::class.java)
        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenReturn(progress(allowManual = false))
        Mockito.`when`(explore.state(userId)).thenReturn(
            ExploreStateDto(
                catalogueEdition = "ed1",
                revision = "r1",
                places = listOf(
                    ExplorePlaceStateDto(
                        geoEntityId = placeExistingId.toString(),
                        status = ExplorePlaceStatus.WANT,
                        intentRevision = "rev-1",
                        evidenceCount = 0,
                        evidence = emptyList(),
                        currentIntent = WantEpisodeDto("ep1", placeExistingId.toString(), "2026-01-01T00:00:00Z"),
                    )
                ),
            )
        )

        val placeSlugs = catalogue.places.take(2).map { it.slug }
        val ctrl = PublicGuestMergeController(
            currentUser = currentUser,
            countryCatalog = countryCatalog,
            syncMutation = sync,
            publicCatalogue = catalogue,
            exploreServiceProvider = exploreProvider(explore),
            placeIdResolver = { p ->
                when (p.slug) {
                    placeSlugs[0] -> placeColosseumId
                    placeSlugs[1] -> placeExistingId
                    else -> null
                }
            },
        )

        val resp = ctrl.preview(
            GuestMergePreviewRequest(
                selectedMapKeys = listOf("Poland", "ITA", "BOGUS_XYZ"),
                definition = "UN_193",
                wishlistSlugs = listOf(placeSlugs[0], placeSlugs[1], "no-such-place-xyz"),
            )
        )
        assertEquals(HttpStatus.OK, resp.statusCode)
        val body = resp.body!!
        assertEquals(userId.toString(), body["accountId"])
        assertEquals(listOf("ITA"), body["toAdd"])
        assertEquals(listOf("POL"), body["alreadyVisited"])
        assertEquals(listOf("BOGUS_XYZ"), body["countriesUnsupported"])
        assertEquals(1, (body["wishlistToAdd"] as List<*>).size)
        assertEquals(1, (body["wishlistAlreadyWanted"] as List<*>).size)
        assertEquals(listOf("no-such-place-xyz"), body["wishlistUnsupported"])
        assertEquals(true, body["requiresManualCountryOptIn"])
        assertTrue(resp.headers.cacheControl.orEmpty().contains("no-store"))

        // Explicit limit validation (never silent .take(300) truncation)
        val oversized = ctrl.preview(GuestMergePreviewRequest(selectedMapKeys = (1..301).map { "POL" }))
        assertEquals(HttpStatus.BAD_REQUEST, oversized.statusCode)
        assertEquals("payload_limit_exceeded", oversized.body!!["error"])
    }

    @Test
    fun `commit handles distinct 409 codes, partial failure, wishlist merge, and idempotent retries`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val mapper = JsonMapper.builder().build()
        val capturedVisits = mutableListOf<SyncMutationCommand>()
        val capturedWants = mutableListOf<WantMutationDto>()
        var itaPersisted = false
        val sync = Mockito.mock(SyncMutationService::class.java) { inv ->
            if (inv.method.name == "apply") {
                val cmd = inv.getArgument<SyncMutationCommand>(1)
                capturedVisits += cmd
                if (cmd.visit?.geoEntityId == itaId) itaPersisted = true
                mapper.createObjectNode()
            } else {
                Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }
        val placeSlug = catalogue.places.first().slug
        val explore = Mockito.mock(ExploreService::class.java) { inv ->
            when (inv.method.name) {
                "state" -> ExploreStateDto("ed1", "r1", emptyList())
                "mutate" -> {
                    val cmd = inv.getArgument<WantMutationDto>(2)
                    capturedWants += cmd
                    WantMutationResultDto(
                        intentRevision = "rev-2",
                        appliedIntent = WantAppliedIntentDto(
                            placeColosseumId.toString(),
                            WantEpisodeDto("ep-new", placeColosseumId.toString(), "2026-01-01T00:00:00Z"),
                        ),
                    )
                }
                else -> Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }

        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenAnswer {
            progress(allowManual = itaPersisted, polVisited = true, itaVisited = itaPersisted)
        }
        Mockito.`when`(
            countryCatalog.updateIncludedCategories(
                userId = userId,
                includedCategoryCodes = null,
                countWesternSaharaCityVisits = null,
                acceptLanguage = "en",
                allowManualCountryMarking = true,
            )
        ).thenReturn(progress(allowManual = true, polVisited = true, itaVisited = false))

        val ctrl = PublicGuestMergeController(
            currentUser = currentUser,
            countryCatalog = countryCatalog,
            syncMutation = sync,
            publicCatalogue = catalogue,
            exploreServiceProvider = exploreProvider(explore),
            placeIdResolver = { p -> if (p.slug == placeSlug) placeColosseumId else null },
        )

        // Account switch -> 409 account_mismatch
        val mismatch = ctrl.commit(GuestMergeCommitRequest("m1", "other-account", listOf("ITA"), emptyList(), true))
        assertEquals(HttpStatus.CONFLICT, mismatch.statusCode)
        assertEquals("account_mismatch", mismatch.body!!["error"])

        // Missing opt-in -> 409 manual_country_opt_in_required
        val noOptIn = ctrl.commit(GuestMergeCommitRequest("m1", userId.toString(), listOf("ITA"), emptyList(), false))
        assertEquals(HttpStatus.CONFLICT, noOptIn.statusCode)
        assertEquals("manual_country_opt_in_required", noOptIn.body!!["error"])

        // Mixed commit with unknown entry -> honest "partial" status, verified country + want persisted
        val partial = ctrl.commit(
            GuestMergeCommitRequest(
                clientMutationId = "m1",
                expectedAccountId = userId.toString(),
                selectedMapKeys = listOf("ITA", "POL", "UNKNOWN_X"),
                wishlistSlugs = listOf(placeSlug),
                enableManualCountryMarking = true,
            )
        )
        assertEquals(HttpStatus.OK, partial.statusCode)
        assertEquals("partial", partial.body!!["status"])
        assertEquals(listOf("ITA"), partial.body!!["committedCountries"])
        assertEquals(listOf("POL"), partial.body!!["skippedExistingCountries"])
        assertEquals(listOf(placeSlug), partial.body!!["committedWishlist"])
        assertEquals(1, (partial.body!!["failedCountries"] as List<*>).size)

        val visitCmd = capturedVisits.single()
        val visit = requireNotNull(visitCmd.visit)
        assertEquals(VisitDatePrecision.UNKNOWN, visit.precision)
        assertNull(visit.startsOn)
        assertEquals(false, visit.firstVisitOnly)
        assertTrue(visitCmd.requireManualVisitFingerprint)

        val wantCmd = capturedWants.single()
        assertEquals(WantAction.SET, wantCmd.action)

        // Idempotent retry produces identical deterministic UUID for wishlist op
        ctrl.commit(GuestMergeCommitRequest("m1", userId.toString(), emptyList(), listOf(placeSlug), false))
        assertEquals(capturedWants[0].operationId, capturedWants[1].operationId)
    }

    @Test
    fun `commit treats failed country read-back as pending_verification and never marks it saved`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val mapper = JsonMapper.builder().build()
        var progressCalls = 0
        val sync = Mockito.mock(SyncMutationService::class.java) { inv ->
            if (inv.method.name == "apply") mapper.createObjectNode() else Mockito.RETURNS_DEFAULTS.answer(inv)
        }
        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenAnswer {
            progressCalls++
            if (progressCalls == 1) progress(allowManual = true, polVisited = true, itaVisited = false)
            else throw RuntimeException("simulated_readback_outage")
        }
        val ctrl = PublicGuestMergeController(
            currentUser = currentUser,
            countryCatalog = countryCatalog,
            syncMutation = sync,
            publicCatalogue = catalogue,
        )

        val resp = ctrl.commit(GuestMergeCommitRequest("m-unverified-c", userId.toString(), listOf("ITA"), emptyList(), true))
        assertEquals(HttpStatus.OK, resp.statusCode)
        val body = resp.body!!
        assertEquals("pending_verification", body["status"])
        assertEquals(emptyList<String>(), body["verifiedCountries"])
        assertEquals(emptyList<String>(), body["committedCountries"])
        assertEquals(0, body["persistedCountryCount"])
        assertEquals(1, body["unverifiedCount"])
        assertEquals(1, (body["unverifiedCountries"] as List<*>).size)
    }

    @Test
    fun `commit rejects bare wishlist revision change when appliedIntent currentIntent is null`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val sync = Mockito.mock(SyncMutationService::class.java)
        val placeSlug = catalogue.places.first().slug
        val explore = Mockito.mock(ExploreService::class.java) { inv ->
            when (inv.method.name) {
                "state" -> ExploreStateDto("ed1", "r1", emptyList())
                "mutate" -> WantMutationResultDto(
                    intentRevision = "rev-changed-but-cleared",
                    appliedIntent = WantAppliedIntentDto(placeColosseumId.toString(), currentIntent = null),
                )
                else -> Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }
        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenReturn(progress(allowManual = true))

        val ctrl = PublicGuestMergeController(
            currentUser = currentUser,
            countryCatalog = countryCatalog,
            syncMutation = sync,
            publicCatalogue = catalogue,
            exploreServiceProvider = exploreProvider(explore),
            placeIdResolver = { p -> if (p.slug == placeSlug) placeColosseumId else null },
        )

        val resp = ctrl.commit(GuestMergeCommitRequest("m-unverified-w", userId.toString(), emptyList(), listOf(placeSlug), false))
        assertEquals(HttpStatus.OK, resp.statusCode)
        val body = resp.body!!
        assertEquals("pending_verification", body["status"])
        assertEquals(emptyList<String>(), body["verifiedWishlist"])
        assertEquals(emptyList<String>(), body["committedWishlist"])
        assertEquals(0, body["persistedWishlistCount"])
        assertEquals(1, body["unverifiedCount"])
        assertEquals(1, (body["unverifiedWishlist"] as List<*>).size)
    }

    @Test
    fun `commit reports mixed verified country and unverified wishlist as partial`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val mapper = JsonMapper.builder().build()
        var itaPersisted = false
        val sync = Mockito.mock(SyncMutationService::class.java) { inv ->
            if (inv.method.name == "apply") {
                itaPersisted = true
                mapper.createObjectNode()
            } else Mockito.RETURNS_DEFAULTS.answer(inv)
        }
        val placeSlug = catalogue.places.first().slug
        val explore = Mockito.mock(ExploreService::class.java) { inv ->
            when (inv.method.name) {
                "state" -> ExploreStateDto("ed1", "r1", emptyList())
                "mutate" -> WantMutationResultDto(
                    intentRevision = "rev-2",
                    appliedIntent = WantAppliedIntentDto(placeColosseumId.toString(), currentIntent = null),
                )
                else -> Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }
        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenAnswer {
            progress(allowManual = true, polVisited = true, itaVisited = itaPersisted)
        }

        val ctrl = PublicGuestMergeController(
            currentUser = currentUser,
            countryCatalog = countryCatalog,
            syncMutation = sync,
            publicCatalogue = catalogue,
            exploreServiceProvider = exploreProvider(explore),
            placeIdResolver = { p -> if (p.slug == placeSlug) placeColosseumId else null },
        )

        val resp = ctrl.commit(GuestMergeCommitRequest("m-mixed-unverified", userId.toString(), listOf("ITA"), listOf(placeSlug), true))
        assertEquals(HttpStatus.OK, resp.statusCode)
        val body = resp.body!!
        assertEquals("partial", body["status"])
        assertEquals(listOf("ITA"), body["verifiedCountries"])
        assertEquals(emptyList<String>(), body["verifiedWishlist"])
        assertEquals(1, body["persistedCountryCount"])
        assertEquals(0, body["persistedWishlistCount"])
        assertEquals(1, body["unverifiedCount"])
        assertEquals(0, body["failedCount"])
    }
}
