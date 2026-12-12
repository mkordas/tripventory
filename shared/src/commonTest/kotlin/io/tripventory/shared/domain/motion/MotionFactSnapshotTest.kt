package io.tripventory.shared.domain.motion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Synthetic fixtures only: no real user data. */
internal object MotionFactFixtures {
    private fun prov(source: MotionFactSource) = MotionFactProvenance(source, "synthetic-1")

    val publicSnapshot = MotionFactSnapshot(
        purpose = MotionPurpose.EDITORIAL_PUBLIC,
        locale = "en",
        privacy = MotionPrivacyPolicy(showNames = true),
        facts = listOf(
            MotionFact(
                MotionFactIds.derive("pub", "be"), MotionFactKind.ENTITY, MotionFactScope(MotionFactScopeKind.CURRENT),
                MotionFactPrecision.EXACT, MotionFactValue.Present, "motion.method.catalogue", prov(MotionFactSource.PUBLIC_CATALOGUE),
                label = "Belgium", evidenceUrl = "https://example.org/be",
            ),
            MotionFact(
                MotionFactIds.derive("pub", "benelux"), MotionFactKind.MEMBERSHIP, MotionFactScope(MotionFactScopeKind.CURRENT),
                MotionFactPrecision.EXACT, MotionFactValue.Count(3, of = 3), "motion.method.catalogue", prov(MotionFactSource.PUBLIC_CATALOGUE),
                label = "Benelux",
            ),
        ),
    )

    const val PRIVATE_SENTINEL = "Secret Town Zq"

    val privateSnapshot = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE,
        locale = "en",
        privacy = MotionPrivacyPolicy(),
        facts = listOf(
            MotionFact(
                MotionFactIds.derive("p", PRIVATE_SENTINEL), MotionFactKind.COUNT, MotionFactScope(MotionFactScopeKind.YEAR, 2026),
                MotionFactPrecision.EXACT, MotionFactValue.Count(0), "motion.method.countries", prov(MotionFactSource.SYNTHETIC),
                labelKey = "motion.label.countries",
            ),
            MotionFact(
                MotionFactIds.derive("p", "distance"), MotionFactKind.DISTANCE, MotionFactScope(MotionFactScopeKind.LIFETIME),
                MotionFactPrecision.UNKNOWN, MotionFactValue.Unknown, "motion.method.distance", prov(MotionFactSource.DERIVED_READ_TIME),
            ),
        ),
    )
}

class MotionFactSnapshotTest {
    private fun codes(s: MotionFactSnapshot) = MotionFactValidator.validate(s).map { it.code }

    @Test
    fun fixturesAreValid() {
        assertTrue(MotionFactValidator.validate(MotionFactFixtures.publicSnapshot).isEmpty())
        assertTrue(MotionFactValidator.validate(MotionFactFixtures.privateSnapshot).isEmpty())
    }

    @Test
    fun serializationIsCanonicalAndStable() {
        val a = MotionFactFixtures.publicSnapshot
        val reordered = a.copy(facts = a.facts.reversed())
        assertEquals(MotionFactValidator.canonicalJson(a), MotionFactValidator.canonicalJson(a))
        assertEquals(64, MotionFactValidator.hash(a).length)
        assertNotEquals(MotionFactValidator.hash(a), MotionFactValidator.hash(reordered)) // fact order is meaningful
        val json = MotionFactValidator.canonicalJson(a)
        assertTrue(json.indexOf("\"facts\"") < json.indexOf("\"locale\"") && json.indexOf("\"kind\"") > 0)
    }

    @Test
    fun idsAreDeterministicOpaqueAndSaltScoped() {
        val id = MotionFactIds.derive("s", "country:BE")
        assertEquals(id, MotionFactIds.derive("s", "country:BE"))
        assertNotEquals(id, MotionFactIds.derive("t", "country:BE"))
        assertTrue(MotionLimits.refPattern.matches(id))
        assertTrue(MotionFactLimits.idPattern.matches(id))
    }

    @Test
    fun unknownIsNotZero() {
        val s = MotionFactFixtures.privateSnapshot
        assertNotEquals<MotionFactValue>(MotionFactValue.Count(0), MotionFactValue.Unknown)
        val bad = s.copy(facts = listOf(s.facts[1].copy(precision = MotionFactPrecision.EXACT)))
        assertTrue(MotionErrorCode.INVALID_CONTEXT in codes(bad))
        val zeroAsUnknown = s.facts[0].copy(precision = MotionFactPrecision.UNKNOWN)
        assertTrue(MotionErrorCode.INVALID_CONTEXT in codes(s.copy(facts = listOf(zeroAsUnknown))))
    }

    @Test
    fun privateShapeRejectsLiteralsAndEvidence() {
        val f = MotionFactFixtures.privateSnapshot.facts[0]
        val s = MotionFactFixtures.privateSnapshot
        assertTrue(MotionErrorCode.PRIVACY_VIOLATION in codes(s.copy(facts = listOf(f.copy(label = "Paris")))))
        assertTrue(MotionErrorCode.PRIVACY_VIOLATION in codes(s.copy(facts = listOf(f.copy(evidenceUrl = "https://x.org/a")))))
        assertTrue(MotionErrorCode.PRIVACY_VIOLATION in codes(s.copy(privacy = MotionPrivacyPolicy(showIdentifiers = true))))
        // names disabled on a public snapshot also blocks literal labels
        val p = MotionFactFixtures.publicSnapshot
        assertTrue(MotionErrorCode.PRIVACY_VIOLATION in codes(p.copy(privacy = MotionPrivacyPolicy(showNames = false))))
    }

    @Test
    fun noPrivateLiteralLeaksIntoSerializedSnapshot() {
        val json = MotionFactValidator.canonicalJson(MotionFactFixtures.privateSnapshot)
        assertFalse(json.contains(MotionFactFixtures.PRIVATE_SENTINEL))
        // the sentinel in any text-carrying field is rejected before it can serialize
        val f = MotionFactFixtures.privateSnapshot.facts[0]
        val sn = MotionFactFixtures.PRIVATE_SENTINEL
        for (bad in listOf(f.copy(labelKey = sn), f.copy(methodKey = sn), f.copy(label = sn), f.copy(id = sn),
            f.copy(provenance = MotionFactProvenance(MotionFactSource.SYNTHETIC, sn)),
            f.copy(value = MotionFactValue.Measure(1, sn)))) {
            assertTrue(codes(MotionFactFixtures.privateSnapshot.copy(facts = listOf(bad))).isNotEmpty(), "$bad")
        }
        assertFalse(json.contains("label\":"))
        assertFalse(json.contains("evidenceUrl"))
    }

    @Test
    fun boundsAndShapeChecks() {
        val s = MotionFactFixtures.privateSnapshot
        val f = s.facts[0]
        assertTrue(MotionErrorCode.DUPLICATE_ID in codes(s.copy(facts = listOf(f, f))))
        assertTrue(MotionErrorCode.UNSAFE_REFERENCE in codes(s.copy(facts = listOf(f.copy(id = "Paris")))))
        assertTrue(MotionErrorCode.INVALID_HEADLINE_KEY in codes(s.copy(facts = listOf(f.copy(methodKey = "trip.ParisHotel")))))
        assertTrue(MotionErrorCode.INVALID_CONTEXT in codes(s.copy(facts = listOf(f.copy(scope = MotionFactScope(MotionFactScopeKind.LIFETIME, 2026))))))
        assertTrue(MotionErrorCode.OUT_OF_RANGE in codes(s.copy(facts = listOf(f.copy(value = MotionFactValue.Count(-1))))))
        assertTrue(MotionErrorCode.OUT_OF_RANGE in codes(s.copy(facts = listOf(f.copy(value = MotionFactValue.Count(5, of = 3))))))
        val many = (0..MotionFactLimits.MAX_FACTS).map { f.copy(id = MotionFactIds.derive("x", "$it")) }
        assertTrue(MotionErrorCode.TOO_MANY in codes(s.copy(facts = many)))
        assertTrue(MotionErrorCode.UNSAFE_REFERENCE in codes(MotionFactFixtures.publicSnapshot.let {
            it.copy(facts = listOf(it.facts[0].copy(evidenceUrl = "javascript:alert(1)")))
        }))
    }

    @Test
    fun kindAndProvenanceMustFitTheValueAndPurpose() {
        val s = MotionFactFixtures.privateSnapshot
        val f = s.facts[0]
        assertTrue(MotionErrorCode.INVALID_CONTEXT in codes(s.copy(facts = listOf(f.copy(kind = MotionFactKind.DISTANCE)))))
        assertTrue(MotionErrorCode.INVALID_CONTEXT in codes(s.copy(facts = listOf(f.copy(kind = MotionFactKind.SET_PROGRESS)))))
        val p = MotionFactFixtures.publicSnapshot
        val userFact = p.facts[0].copy(provenance = MotionFactProvenance(MotionFactSource.USER_CONFIRMED, "catalogue-2026.12"))
        assertTrue(MotionErrorCode.PRIVACY_VIOLATION in codes(p.copy(facts = listOf(userFact))))
        val catalogueOnPersonal = f.copy(provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, "catalogue-2026.12"))
        assertTrue(MotionErrorCode.PRIVACY_VIOLATION in codes(s.copy(facts = listOf(catalogueOnPersonal))))
    }

    @Test
    fun snapshotIdsFeedScriptValidation() {
        val ids = MotionFactFixtures.publicSnapshot.factIds.toList()
        val (a, b) = ids
        fun script(vararg refs: String) = MotionFixtures.editorialJson
            .replace("\"be\",\"nl\",\"lu\"", refs.joinToString(",") { "\"$it\"" })
            .replace("\"benelux_membership\"", "\"$b\"")
        val ok = MotionFixtures.decodeOk(script(a, b), known = ids.toSet())
        assertEquals(MotionPurpose.EDITORIAL_PUBLIC, ok.script.purpose)
        val bad = MotionFixtures.errorsOf(script(a, "fffffffffffffffffffff"), known = ids.toSet())
        assertTrue(bad.isNotEmpty() && bad.all { it.code == MotionErrorCode.UNKNOWN_FACT_REF })
    }
}
