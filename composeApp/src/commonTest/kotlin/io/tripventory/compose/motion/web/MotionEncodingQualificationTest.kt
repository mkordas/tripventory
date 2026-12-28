package io.tripventory.compose.motion.web

import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MotionEncodingQualificationTest {
    private val good = EncodingObservation(
        apiPresent = true, configSupported = true, requestedFrames = 600, encodedFrames = 600,
        inspectedFrames = 600, dropped = 0, duplicated = 0, cadenceExact = true,
        decodedIdentityExact = true, decodedCadenceExact = true, observedWidth = 2160, observedHeight = 3840,
    )

    private fun verdict(o: EncodingObservation, p: MotionOutputProfile = MotionOutputProfile.NATIVE_STORY_9_16) =
        MotionEncodingQualification.evaluate(p, o)

    @Test
    fun verifiesOnlyExactNativeFramesOnBothProfiles() {
        for (p in MotionOutputProfile.allNative) assertEquals(EncodingFinding.VERIFIED,
            verdict(good.copy(observedWidth = p.width, observedHeight = p.height), p).finding)
    }

    @Test
    fun explicitUnsupportedStatusWhenApiOrConfigIsMissing() {
        assertEquals(EncodingFinding.UNSUPPORTED, verdict(good.copy(apiPresent = false)).finding)
        assertEquals(EncodingFinding.UNSUPPORTED, verdict(good.copy(configSupported = false)).finding)
    }

    @Test
    fun droppedDuplicatedShortOrOffCadenceIsNeverVerified() {
        val bad = listOf(
            good.copy(dropped = 1), good.copy(duplicated = 1), good.copy(encodedFrames = 599),
            good.copy(inspectedFrames = 599), good.copy(cadenceExact = false),
            good.copy(decodedIdentityExact = false), good.copy(decodedCadenceExact = false),
            good.copy(observedWidth = 1080), good.copy(observedHeight = null),
            good.copy(silentFallback = true), good.copy(requestedFrames = 599, encodedFrames = 599, inspectedFrames = 599),
            good.copy(requestedFrames = 3601, encodedFrames = 3601, inspectedFrames = 3601),
        )
        for (o in bad) assertEquals(EncodingFinding.INCONCLUSIVE, verdict(o).finding, o.toString())
    }

    @Test
    fun theCeilingIsAcceptedAndNoFindingEnablesExport() {
        val ceiling = good.copy(requestedFrames = 3600, encodedFrames = 3600, inspectedFrames = 3600)
        assertEquals(EncodingFinding.VERIFIED, verdict(ceiling).finding)
        assertFalse(verdict(ceiling).enablesExport)
        assertFalse(verdict(good.copy(apiPresent = false)).enablesExport)
    }
}
