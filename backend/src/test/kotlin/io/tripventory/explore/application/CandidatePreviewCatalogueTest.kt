package io.tripventory.explore.application

import io.tripventory.common.UnauthorizedException
import io.tripventory.explore.api.CandidatePreviewController
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.identity.CurrentUserProvider
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.context.request.ServletWebRequest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CandidatePreviewCatalogueTest {
    // HTTP contract tests isolate persistence; PlaceSnapshotIntegrationTest exercises the real catalogue database.
    private val editorialScores = EditorialCandidateScores(mock(JdbcTemplate::class.java), UnescoCatalogLoader())

    @Test
    fun `snapshot includes all mapped candidates with unique research and known canonical identities`() {
        val snapshot = CandidatePreviewCatalogue().snapshot
        assertTrue(snapshot.places.size >= 3000)
        assertEquals(64, snapshot.revision.length)
        assertEquals(snapshot.places.size, snapshot.places.map { it.id }.toSet().size)
        val known = snapshot.places.mapNotNull { it.canonicalIdentity }
        assertTrue(known.isNotEmpty())
        assertEquals(known.size, known.toSet().size)
        assertTrue(snapshot.places.all { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 })
        assertTrue(snapshot.places.all { it.score == null }, "The preview catalogue must not contain pilot scores")
        assertEquals("9/11 Memorial", snapshot.places.first { it.id == "9-11-memorial" }.name)
    }
    @Test
    fun `pilot entitlement denies missing or malformed config and other accounts without caching`() {
        val owner = UUID(0, 1)
        var account: UUID? = owner
        val user = object : CurrentUserProvider {
            override fun requireUserId(): UUID = account ?: throw UnauthorizedException("No session")
        }
        val catalogue = CandidatePreviewCatalogue()
        assertEquals(false, CandidatePreviewController(user, catalogue, editorialScores).pilotAccess().body)
        assertEquals(false, CandidatePreviewController(user, catalogue, editorialScores, "0-0-0-0-1").pilotAccess().body)
        val enabled = CandidatePreviewController(user, catalogue, editorialScores, owner.toString())
        assertEquals(true, enabled.pilotAccess().body)
        assertEquals("no-store", enabled.pilotAccess().headers.cacheControl)
        val ownerBatch = enabled.approvedScores()
        assertEquals("no-store", ownerBatch.headers.cacheControl)
        assertEquals(ApprovedSightScoreSeeds.entries.size, ownerBatch.body?.size)
        assertEquals(966, ownerBatch.body?.get("ha-long-bay")?.wow)
        account = UUID(0, 2)
        assertEquals(false, enabled.pilotAccess().body)
        val ordinaryBatch = enabled.approvedScores()
        assertEquals("no-store", ordinaryBatch.headers.cacheControl)
        assertEquals(ownerBatch.body, ordinaryBatch.body)
        account = null
        assertFailsWith<UnauthorizedException> { enabled.pilotAccess() }
        assertFailsWith<UnauthorizedException> { enabled.approvedScores() }
    }

    @Test
    fun `conditional read verifies session and returns no payload for the same revision`() {
        var authorized = true
        val user = object : CurrentUserProvider {
            override fun requireUserId(): UUID {
                if (!authorized) throw UnauthorizedException("No session")
                return UUID(0, 1)
            }
        }
        val controller = CandidatePreviewController(user, CandidatePreviewCatalogue(), editorialScores)
        fun request(etag: String? = null): ServletWebRequest {
            val servlet = MockHttpServletRequest("GET", "/api/v1/explore/candidate-preview")
            etag?.let { servlet.addHeader("If-None-Match", it) }
            return ServletWebRequest(servlet, MockHttpServletResponse())
        }
        val first = controller.preview(request())
        val tag = requireNotNull(first.headers.eTag)
        assertEquals(200, first.statusCode.value())
        val payload = requireNotNull(first.body)
        assertTrue(payload.places.size >= 3000)
        assertTrue(payload.places.all { it.score == null }, "A normal authenticated account receives geometry only")
        val same = controller.preview(request(tag))
        assertEquals(304, same.statusCode.value())
        assertNull(same.body)
        assertEquals(200, controller.preview(request("\"different\"")).statusCode.value())
        authorized = false
        assertFailsWith<UnauthorizedException> { controller.preview(request(tag)) }
    }

}
