package io.tripventory.compose.motion.export

import io.tripventory.shared.domain.motion.*

/** Same ten-second synthetic film on Android and iPhone. No account data. */
internal object MotionSample {
    private val fact = MotionFact(
        MotionFactIds.derive("test", "distance"), MotionFactKind.DISTANCE,
        MotionFactScope(MotionFactScopeKind.LIFETIME), MotionFactPrecision.APPROXIMATE,
        MotionFactValue.Measure(12345, "km"), "motion.method.recordedFlightGreatCircle",
        MotionFactProvenance(MotionFactSource.SYNTHETIC, "synthetic-1"), "motion.fact.recordedFlightGreatCircle",
    )
    val snapshot = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE, locale = "pl", privacy = MotionPrivacyPolicy(), facts = listOf(fact),
    )

    fun request(p: MotionOutputProfile): MotionLocalExportRequest {
        require(p in MotionOutputProfile.allNative)
        val script = MotionScript(
            1, snapshot.purpose, p.format, snapshot.locale, seed = 1, context = StoryContext(StoryContextKind.LIFETIME),
            privacy = snapshot.privacy, scenes = listOf(
                MotionScene.Hook("hook", 90, headlineKey = "motion.story.hook.lifetime"),
                MotionScene.Stat("beat1", 150, MotionTransition.FADE, 15,
                    headlineKey = "motion.story.lifetime.recordedFlightGreatCircle", factRefs = listOf(fact.id)),
                MotionScene.EndCard("end", 75, headlineKey = "motion.story.end"),
            ),
        )
        val hash = MotionCanonical.hash(script)
        val facts = MotionFactValidator.hash(snapshot)
        val manifest = MotionProjectManifest.hash("test", 2, hash, facts, facts, "utc", "rules", "synthetic-1", p.format)
        val revision = AuthorizedMotionRevision("test", 2, script, hash, facts, facts, "utc", "rules", "synthetic-1",
            manifest, p.format, MotionFactValidator.canonicalJson(snapshot))
        return MotionLocalExportRequest(revision, p, 600, true, "test",
            localExportPin(manifest, "test", true), MotionJobRevision(1, hash))
    }
}
