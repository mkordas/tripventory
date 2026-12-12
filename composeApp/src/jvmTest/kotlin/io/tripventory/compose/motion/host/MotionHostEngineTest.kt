package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.motion.MotionDecodeResult
import io.tripventory.shared.domain.motion.MotionProfileResolution
import io.tripventory.shared.domain.motion.MotionProfileResolver
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MotionHostEngineTest {
    private val scriptJson = """
    {"schemaVersion":1,"purpose":"EDITORIAL_PUBLIC","format":"STORY_9_16","locale":"en","theme":"TRIPVENTORY","fps":30,"seed":42,
     "context":{"kind":"EDITORIAL_TOPIC","ref":"benelux"},"privacy":{"preset":"AGGREGATE","showNames":true},
     "scenes":[{"type":"HOOK","id":"hook","frames":300,"headlineKey":"motion.editorial.threeCountries"},
               {"type":"END_CARD","id":"end","frames":300,"headlineKey":"motion.editorial.howMany"}]}
    """.trimIndent()

    private fun hash(): String {
        val script = (MotionScriptDecoder.decode(scriptJson) as MotionDecodeResult.Success).script
        return (MotionProfileResolver.resolve(script, true) as MotionProfileResolution.Resolved).manifestHash
    }

    private fun handoff(hash: String = hash(), until: Long = 2_000, accept: Boolean = true) =
        MotionHostHandoff("rev-1", 1, hash, until, synthetic = true, acceptLegacyResample = accept)

    private fun engine(now: Long = 1_000) = MotionHostEngine(FakeMotionEncoder(), nowMs = { now })
    private fun dir() = Files.createTempDirectory("motion-host").toFile()

    @Test fun savesSyntheticFixtureAtomically() {
        val out = dir()
        val r = assertIs<MotionHostResult.Saved>(engine().export(handoff(), scriptJson, out, true))
        assertEquals(1200, r.frames)
        assertTrue(r.file.readText().startsWith("FAKE-MP4 2160x3840 fps=60 frames=1200"))
        assertEquals(listOf(r.file.name), out.list()!!.toList())
        assertTrue(r.disclosure != null)
    }

    @Test fun requiresExplicitAuthorization() =
        assertEquals(MotionHostRefusal.NOT_AUTHORIZED, (engine().export(handoff(), scriptJson, dir(), false) as MotionHostResult.Refused).reason)

    @Test fun staleManifestRefused() =
        assertEquals(MotionHostRefusal.STALE_MANIFEST, (engine().export(handoff("0".repeat(64)), scriptJson, dir(), true) as MotionHostResult.Refused).reason)

    @Test fun expiredAuthorizationRefused() =
        assertEquals(MotionHostRefusal.AUTHORIZATION_EXPIRED, (engine(5_000).export(handoff(), scriptJson, dir(), true) as MotionHostResult.Refused).reason)

    @Test fun legacyNeedsExplicitChoice() =
        assertEquals(MotionHostRefusal.NEEDS_LEGACY_CHOICE, (engine().export(handoff(accept = false), scriptJson, dir(), true) as MotionHostResult.Refused).reason)

    @Test fun nonSyntheticWithFakeEncoderOrOfflineIsRefused() {
        val real = handoff().copy(synthetic = false)
        assertEquals(MotionHostRefusal.ENCODER_NOT_ALLOWED, (engine().export(real, scriptJson, dir(), true) as MotionHostResult.Refused).reason)
        val noFake = object : MotionLocalEncoder by FakeMotionEncoder() { override val synthetic = false }
        val offline = MotionHostEngine(noFake, nowMs = { 1_000 })
        assertEquals(MotionHostRefusal.SERVER_UNAVAILABLE, (offline.export(real, scriptJson, dir(), true) as MotionHostResult.Refused).reason)
        val stale = MotionHostEngine(noFake, { AuthorityVerdict.STALE }, { 1_000 })
        assertEquals(MotionHostRefusal.SERVER_STALE, (stale.export(real, scriptJson, dir(), true) as MotionHostResult.Refused).reason)
    }

    @Test fun invalidScriptLeavesNoFile() {
        val out = dir()
        assertEquals(MotionHostRefusal.INVALID_SCRIPT, (engine().export(handoff(), "{}", out, true) as MotionHostResult.Refused).reason)
        assertTrue(out.list()!!.isEmpty())
    }

    @Test fun handoffRejectsSecretsAndBadHash() {
        val ok = """{"revisionId":"r1","revisionNumber":1,"manifestHash":"${"a".repeat(64)}","authorizedUntilMs":5}"""
        assertTrue(MotionHostHandoff.parse(ok).isSuccess)
        assertTrue(MotionHostHandoff.parse(ok.replace("}", ""","accessToken":"x"}""")).isFailure)
        assertTrue(MotionHostHandoff.parse(ok.replace("a".repeat(64), "zz")).isFailure)
    }
}
