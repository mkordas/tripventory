package io.tripventory.motion.application.catalogue

import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionPurpose
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MotionCatalogueFactResolverTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val clock = Clock.fixed(Instant.parse("2026-12-12T00:00:00Z"), ZoneOffset.UTC)
    private val pending = PublicFactCatalogue.load()
    private val shipped = pending.map { it.copy(verification = PublicFactVerification.VERIFIED, rightsEvidenceUrl = "https://example.org/rights", methodology = "Test method", reviewReference = "test-review", rightsApproved = true, approval = PublicFactApproval.EDITORIAL_APPROVED) }
    private val canonical = PublicFactCanonicalLookup { r, _ -> CanonicalPublicSubject(r.subject, r.label) }
    private val resolver = MotionCatalogueFactResolver(shipped, canonical, clock)
    private val all = setOf("set:benelux", "airport:ZUDC", "airport:SLLP")

    private fun row(license: String = "CC0", credit: String = "Credit", url: String = "https://example.org/x", asOf: LocalDate = LocalDate.of(2026, 12, 1),
        timeSensitive: Boolean = false, approval: PublicFactApproval = PublicFactApproval.NONE) = shipped.first { it.subject == "airport:ZUDC" }
        .copy(license = license, credit = credit, sourceUrl = url, asOf = asOf, timeSensitive = timeSensitive, approval = approval)

    private fun excluded(r: PublicFactRecord) =
        MotionCatalogueFactResolver(listOf(r), canonical, clock).resolve(PublicFactRequest(setOf(r.subject))).excluded.map { it.reason }

    @Test fun `resolves benelux and two airport elevations deterministically`() {
        val a = resolver.resolve(PublicFactRequest(all))
        val b = resolver.resolve(PublicFactRequest(all.reversed().toSet()))
        assertEquals(a, b)
        assertEquals(MotionPurpose.EDITORIAL_PUBLIC, a.snapshot.purpose)
        assertEquals(3, a.snapshot.facts.size)
        assertTrue(MotionFactValidator.validate(a.snapshot).isEmpty())
        assertEquals(MotionFactValidator.hash(a.snapshot), MotionFactValidator.hash(b.snapshot))
        assertTrue(a.snapshot.facts.all { it.provenance.source == MotionFactSource.PUBLIC_CATALOGUE && it.evidenceUrl != null })
        val benelux = a.snapshot.facts.map { it.value }.filterIsInstance<MotionFactValue.Count>().single()
        assertEquals(MotionFactValue.Count(3, 3), benelux)
        assertEquals(2, a.snapshot.facts.count { it.value is MotionFactValue.Measure })
        assertEquals(3, a.attributions.size)
        assertTrue(a.attributions.all { it.credit.isNotBlank() && it.license.isNotBlank() })
    }

    @Test fun `unknown subject is excluded not invented`() {
        val r = resolver.resolve(PublicFactRequest(setOf("set:atlantis")))
        assertTrue(r.snapshot.facts.isEmpty())
        assertEquals(PublicFactExclusion.UNKNOWN_SUBJECT, r.excluded.single().reason)
    }

    @Test fun `unlicensed, uncredited and unsafe sources are excluded`() {
        assertEquals(listOf(PublicFactExclusion.LICENSE_NOT_ALLOWED), excluded(row(license = "ALL-RIGHTS-RESERVED")))
        assertEquals(listOf(PublicFactExclusion.MISSING_CREDIT), excluded(row(license = "CC-BY-4.0", credit = "")))
        assertEquals(listOf(PublicFactExclusion.UNSAFE_SOURCE), excluded(row(url = "http://example.org/x")))
        assertEquals(emptyList<PublicFactExclusion>(), excluded(row(license = "CC-BY-4.0")))
    }

    @Test fun `staleness and future dates are enforced and time-sensitive claims need approval`() {
        assertEquals(listOf(PublicFactExclusion.STALE), excluded(row(asOf = LocalDate.of(2010, 1, 1))))
        assertEquals(listOf(PublicFactExclusion.INVALID), excluded(row(asOf = today.plusDays(1))))
        assertEquals(listOf(PublicFactExclusion.STALE), excluded(row(timeSensitive = true, asOf = today.minusDays(400), approval = PublicFactApproval.EDITORIAL_APPROVED)))
        assertEquals(listOf(PublicFactExclusion.NEEDS_EDITORIAL_APPROVAL), excluded(row(timeSensitive = true)))
        assertEquals(emptyList<PublicFactExclusion>(), excluded(row(timeSensitive = true, approval = PublicFactApproval.EDITORIAL_APPROVED)))
    }

    @Test fun `subject bound and no personal sources`() {
        assertThrows<IllegalArgumentException> { resolver.resolve(PublicFactRequest((1..26).map { "set:s$it" }.toSet())) }
        val snap = resolver.resolve(PublicFactRequest(all)).snapshot
        assertTrue(snap.facts.none { it.provenance.source in setOf(MotionFactSource.USER_CONFIRMED, MotionFactSource.DERIVED_READ_TIME, MotionFactSource.IMPORTED) })
    }

    @Test fun `parser fails loudly on bad rows`() {
        val head = PublicFactCatalogue.header.joinToString("\t")
        assertThrows<IllegalArgumentException> { PublicFactCatalogue.parse("wrong\theader\nx") }
        assertThrows<IllegalArgumentException> { PublicFactCatalogue.parse("$head\nonly\tthree\tcols") }
        val line = "set:benelux\tmembers\tMEMBERSHIP\tCOUNT\t3\t3\t\tCURRENT\tB\tmotion.a\tmotion.b\tcatalogue-2026.12\thttps://x.org\tS\t2026-12-01\tCC0\tC\ttrue\tNONE\tPENDING\t\t\t\tfalse\t\t"
        assertEquals(1, PublicFactCatalogue.parse("$head\n$line").size)
        assertThrows<IllegalArgumentException> { PublicFactCatalogue.parse("$head\n$line\n$line") }
    }

    @Test fun `malformed shape is excluded not fatal, bad locale and duplicate keys rejected`() {
        val bad = row().copy(kind = io.tripventory.shared.domain.motion.MotionFactKind.COUNT, of = 5)
        assertEquals(listOf(PublicFactExclusion.INVALID), excluded(bad))
        assertEquals(listOf(PublicFactExclusion.INVALID), excluded(row().copy(n = 2_000_000_000L)))
        assertThrows<IllegalArgumentException> { resolver.resolve(PublicFactRequest(all, locale = "xx")) }
        assertThrows<IllegalArgumentException> { MotionCatalogueFactResolver(listOf(row(), row()), canonical, clock) }
    }
    @Test fun `unreviewed shipped data never becomes an editorial fact`() {
        val result = MotionCatalogueFactResolver(pending, canonical, clock).resolve(PublicFactRequest(all))
        assertTrue(result.snapshot.facts.isEmpty())
        assertEquals(3, result.excluded.size)
        assertTrue(result.attributions.isEmpty())
    }

    @Test fun `invalid HTTPS and missing rights evidence fail closed`() {
        for (url in listOf("https://", "https:///x", "https://user@host.example/x", "https://host.example:8080/x")) {
            assertEquals(listOf(PublicFactExclusion.UNSAFE_SOURCE), excluded(row(url = url)))
        }
        assertEquals(listOf(PublicFactExclusion.MISSING_RIGHTS_EVIDENCE), excluded(row().copy(rightsEvidenceUrl = "")))
        assertEquals(listOf(PublicFactExclusion.UNVERIFIED), excluded(row().copy(reviewReference = "")))
        assertThrows<IllegalArgumentException> { PublicFactCatalogue.parse("") }
    }

    @Test fun `canonical mismatches do not leak a fact`() {
        val result = MotionCatalogueFactResolver(shipped, PublicFactCanonicalLookup { _, _ -> null }, clock)
            .resolve(PublicFactRequest(all))
        assertTrue(result.snapshot.facts.isEmpty())
        assertTrue(result.excluded.all { it.reason == PublicFactExclusion.CANONICAL_MISMATCH })
    }

    @Test fun `negative elevations are valid but negative counts are not`() {
        assertTrue(excluded(row().copy(n = -10)).isEmpty())
        assertEquals(listOf(PublicFactExclusion.INVALID), excluded(row().copy(valueType = PublicFactValueType.COUNT, n = -1, unit = null)))
    }
    @Test fun `all seven locales have approved fixture labels and methods`() {
        for (locale in listOf("en", "pl", "de", "es", "fr", "it", "pt")) {
            val result = resolver.resolve(PublicFactRequest(all, locale))
            assertEquals(3, result.snapshot.facts.size)
            assertTrue(result.attributions.all { it.methodLabel.isNotBlank() })
        }
        val en = resolver.resolve(PublicFactRequest(all, "en"))
        val pl = resolver.resolve(PublicFactRequest(all, "pl"))
        assertEquals(en.snapshot.factIds, pl.snapshot.factIds)
        assertTrue(en.attributions.map { it.methodLabel } != pl.attributions.map { it.methodLabel })
    }

    @Test fun `unknown values and unapproved ODbL obligations are excluded`() {
        assertEquals(listOf(PublicFactExclusion.UNKNOWN_VALUE), excluded(row().copy(valueType = PublicFactValueType.UNKNOWN, n = null, unit = null)))
        assertEquals(listOf(PublicFactExclusion.MISSING_RIGHTS_EVIDENCE), excluded(row(license = "ODbL-1.0")))
        assertEquals(listOf(PublicFactExclusion.MISSING_RIGHTS_EVIDENCE), excluded(row().copy(rightsApproved = false)))
    }
    @Test fun `present facts and stable capped resolution`() {
        val present = row().copy(attribute = "presence", kind = io.tripventory.shared.domain.motion.MotionFactKind.ENTITY,
            valueType = PublicFactValueType.PRESENT, n = null, unit = null)
        assertTrue(excluded(present).isEmpty())
        val many = (0..500).map { row().copy(attribute = "elevation$it") }
        val a = MotionCatalogueFactResolver(many, canonical, clock).resolve(PublicFactRequest(setOf(row().subject)))
        val b = MotionCatalogueFactResolver(many.reversed(), canonical, clock).resolve(PublicFactRequest(setOf(row().subject)))
        assertEquals(a, b)
        assertEquals(500, a.snapshot.facts.size)
        assertEquals(PublicFactExclusion.LIMIT_EXCEEDED, a.excluded.single().reason)
    }
}
