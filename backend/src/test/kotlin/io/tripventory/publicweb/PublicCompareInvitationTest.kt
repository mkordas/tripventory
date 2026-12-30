package io.tripventory.publicweb

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.compare.PublicCompareInvitationService
import io.tripventory.publicweb.compare.RevokeInvitationOutcome
import io.tripventory.publicweb.web.CreateCompareInviteRequest
import io.tripventory.publicweb.web.PublicCompareInvitationController
import io.tripventory.publicweb.web.ResolveCompareInviteRequest
import io.tripventory.publicweb.web.RevokeCompareInviteRequest
import io.tripventory.publicweb.web.StatusCompareInvitesRequest
import org.springframework.http.HttpStatus
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicCompareInvitationTest {
    private val catalogue = PublicCatalogueFacade(PublicWorldMapGeometry())

    private class MutableClock(var current: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = current
        fun advance(d: Duration) { current = current.plus(d) }
    }

    @Test
    fun `create resolve revoke lifecycle enforces separate owner authority and expiry`() {
        val clock = MutableClock(Instant.parse("2026-12-30T12:00:00Z"))
        val service = PublicCompareInvitationService(catalogue, clock = clock)
        val controller = PublicCompareInvitationController(service)

        val un193 = catalogue.countriesInDefinition(CountryDefinition.UN_193).map { it.mapKey }
        val setA = un193.take(133)
        val setB = (un193.take(61) + un193.drop(133).take(13)).toSet()

        val createdResp = controller.create(CreateCompareInviteRequest(setA, "UN_193", 7))
        assertEquals(HttpStatus.CREATED, createdResp.statusCode)
        assertTrue(createdResp.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("no-referrer", createdResp.headers.getFirst("Referrer-Policy"))
        assertEquals("noindex, nofollow", createdResp.headers.getFirst("X-Robots-Tag"))

        val shareToken = createdResp.body!!["shareToken"] as String
        val manageToken = createdResp.body!!["manageToken"] as String
        assertTrue(shareToken.length >= 40)
        assertTrue(manageToken.length >= 40)
        assertNotEquals(shareToken, manageToken)

        // Browser B resolves shareToken privately and verifies A=133, B=74, I=61 math
        val resolvedResp = controller.resolve(ResolveCompareInviteRequest(shareToken))
        assertEquals(HttpStatus.OK, resolvedResp.statusCode)
        @Suppress("UNCHECKED_CAST")
        val resolvedA = (resolvedResp.body!!["countryKeys"] as List<String>).toSet()
        val cmp = catalogue.compareSets(resolvedA, setB, CountryDefinition.UN_193)
        assertEquals(133, cmp.totalA)
        assertEquals(74, cmp.totalB)
        assertEquals(61, cmp.intersection.size)
        assertEquals(72, cmp.onlyA.size)
        assertEquals(13, cmp.onlyB.size)
        assertEquals(146, cmp.union.size)

        // Recipient trying to revoke with shareToken or bogus token is denied (403)
        val forbidden1 = controller.revoke(RevokeCompareInviteRequest(shareToken, shareToken))
        assertEquals(HttpStatus.FORBIDDEN, forbidden1.statusCode)
        val forbidden2 = controller.revoke(RevokeCompareInviteRequest(shareToken, "a".repeat(43)))
        assertEquals(HttpStatus.FORBIDDEN, forbidden2.statusCode)
        assertNotNull(service.resolve(shareToken))

        // Owner revokes with manageToken -> 204, subsequent resolve fails closed (404)
        val revoked = controller.revoke(RevokeCompareInviteRequest(shareToken, manageToken))
        assertEquals(HttpStatus.NO_CONTENT, revoked.statusCode)
        assertNull(service.resolve(shareToken))
        val afterRevoke = controller.resolve(ResolveCompareInviteRequest(shareToken))
        assertEquals(HttpStatus.NOT_FOUND, afterRevoke.statusCode)

        // Expiry enforced via controlled clock
        val shortLived = service.create(listOf("Poland", "ITA"), "ISO_249", 1)
        assertNotNull(service.resolve(shortLived.shareToken))
        clock.advance(Duration.ofHours(25))
        assertNull(service.resolve(shortLived.shareToken))
        assertEquals(RevokeInvitationOutcome.Forbidden, service.revoke(shortLived.shareToken, "b".repeat(43)))
    }

    @Test
    fun `multiple active invitations stay independent and status filters revoked and expired`() {
        val clock = MutableClock(Instant.parse("2026-12-30T12:00:00Z"))
        val service = PublicCompareInvitationService(catalogue, clock = clock)
        val controller = PublicCompareInvitationController(service)

        val invA = service.create(listOf("POL"), "UN_193", 7)
        val invB = service.create(listOf("ITA", "ESP"), "UN_193", 7)
        val invC = service.create(listOf("JPN"), "UN_193", 1)

        val status1 = controller.status(StatusCompareInvitesRequest(listOf(invA.shareToken, invB.shareToken, invC.shareToken, "invalid")))
        assertEquals(HttpStatus.OK, status1.statusCode)
        assertTrue(status1.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("no-referrer", status1.headers.getFirst("Referrer-Policy"))
        assertEquals("noindex, nofollow", status1.headers.getFirst("X-Robots-Tag"))
        assertEquals(listOf(invA.shareToken, invB.shareToken, invC.shareToken), status1.body!!["activeTokens"])

        // Revoking A must leave B and C active.
        assertEquals(HttpStatus.NO_CONTENT, controller.revoke(RevokeCompareInviteRequest(invA.shareToken, invA.manageToken)).statusCode)
        assertNull(service.resolve(invA.shareToken))
        assertNotNull(service.resolve(invB.shareToken))
        val status2 = controller.status(StatusCompareInvitesRequest(listOf(invA.shareToken, invB.shareToken, invC.shareToken)))
        assertEquals(listOf(invB.shareToken, invC.shareToken), status2.body!!["activeTokens"])

        // Advancing clock past C's expiry filters C while preserving B.
        clock.advance(Duration.ofHours(25))
        val status3 = controller.status(StatusCompareInvitesRequest(listOf(invB.shareToken, invC.shareToken)))
        assertEquals(listOf(invB.shareToken), status3.body!!["activeTokens"])
    }
}
