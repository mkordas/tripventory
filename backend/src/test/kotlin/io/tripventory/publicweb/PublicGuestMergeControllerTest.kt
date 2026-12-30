package io.tripventory.publicweb

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryItem
import io.tripventory.countries.application.CountryProgress
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.web.GuestMergeCommitRequest
import io.tripventory.publicweb.web.GuestMergePreviewRequest
import io.tripventory.publicweb.web.PublicGuestMergeController
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.visits.domain.VisitDatePrecision
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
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
    private val catalogue = PublicCatalogueFacade(PublicWorldMapGeometry())

    private fun progress(allowManual: Boolean, polVisited: Boolean = true): CountryProgress = CountryProgress(
        visitedCount = if (polVisited) 1 else 0,
        categoryProgress = emptyList(),
        countries = listOf(
            CountryItem(polId, "Poland", "PL", "POL", "POL", "🇵🇱", null, null, null, listOf("UN_193"), polVisited, null),
            CountryItem(itaId, "Italy", "IT", "ITA", "ITA", "🇮🇹", null, null, null, listOf("UN_193"), false, null),
        ),
        countWesternSaharaCityVisits = false,
        allowManualCountryMarking = allowManual,
    )

    @Test
    fun `preview separates toAdd, alreadyVisited, unknown and keeps wishlist local`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val sync = Mockito.mock(SyncMutationService::class.java)
        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenReturn(progress(allowManual = false))

        val ctrl = PublicGuestMergeController(currentUser, countryCatalog, sync, catalogue)
        val resp = ctrl.preview(GuestMergePreviewRequest(listOf("Poland", "ITA", "BOGUS_XYZ"), "UN_193", listOf("colosseum")))
        assertEquals(HttpStatus.OK, resp.statusCode)
        val body = resp.body!!
        assertEquals(userId.toString(), body["accountId"])
        assertEquals(listOf("ITA"), body["toAdd"])
        assertEquals(listOf("POL"), body["alreadyVisited"])
        assertEquals(listOf("BOGUS_XYZ"), body["unknownKeys"])
        assertEquals(true, body["requiresManualCountryOptIn"])
        assertEquals(1, body["wishlistKeptLocalCount"])
    }

    @Test
    fun `commit rejects account mismatch and missing manual opt-in, stores UNKNOWN precision idempotently`() {
        val currentUser = Mockito.mock(CurrentUserProvider::class.java)
        val countryCatalog = Mockito.mock(CountryCatalogService::class.java)
        val mapper = JsonMapper.builder().build()
        val captured = mutableListOf<SyncMutationCommand>()
        val sync = Mockito.mock(SyncMutationService::class.java) { inv ->
            if (inv.method.name == "apply") {
                captured += inv.getArgument<SyncMutationCommand>(1)
                mapper.createObjectNode()
            } else {
                Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }
        Mockito.`when`(currentUser.requireUserId()).thenReturn(userId)
        Mockito.`when`(countryCatalog.progress(userId, "en")).thenReturn(progress(allowManual = false))
        Mockito.`when`(
            countryCatalog.updateIncludedCategories(
                userId = userId,
                includedCategoryCodes = null,
                countWesternSaharaCityVisits = null,
                acceptLanguage = "en",
                allowManualCountryMarking = true,
            )
        ).thenReturn(progress(allowManual = true))

        val ctrl = PublicGuestMergeController(currentUser, countryCatalog, sync, catalogue)

        // Account switch -> 409 Conflict
        val mismatch = ctrl.commit(GuestMergeCommitRequest("m1", "other-account", listOf("ITA"), true))
        assertEquals(HttpStatus.CONFLICT, mismatch.statusCode)
        assertEquals("account_mismatch", mismatch.body!!["error"])

        // Missing opt-in -> 409 Conflict
        val noOptIn = ctrl.commit(GuestMergeCommitRequest("m1", userId.toString(), listOf("ITA"), false))
        assertEquals(HttpStatus.CONFLICT, noOptIn.statusCode)
        assertEquals("manual_country_opt_in_required", noOptIn.body!!["error"])

        // Valid commit -> deterministic idempotency UUID & VisitDatePrecision.UNKNOWN (never invented dates)
        val ok = ctrl.commit(GuestMergeCommitRequest("m1", userId.toString(), listOf("ITA", "POL"), true))
        assertEquals(HttpStatus.OK, ok.statusCode)
        assertEquals(listOf("ITA"), ok.body!!["committedKeys"])
        assertEquals(listOf("POL"), ok.body!!["skippedExistingKeys"])
        val cmd = captured.single()
        val visit = cmd.visit ?: error("Expected visit payload")
        assertEquals(VisitDatePrecision.UNKNOWN, visit.precision)
        assertNull(visit.startsOn)
        assertTrue(cmd.requireManualVisitFingerprint)

        // Retry with same clientMutationId produces identical deterministic UUID
        ctrl.commit(GuestMergeCommitRequest("m1", userId.toString(), listOf("ITA"), true))
        assertEquals(captured[0].clientMutationId, captured[1].clientMutationId)
    }
}
