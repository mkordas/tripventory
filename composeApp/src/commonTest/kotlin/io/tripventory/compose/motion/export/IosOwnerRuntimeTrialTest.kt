package io.tripventory.compose.motion.export

import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosOwnerRuntimeTrialTest {
    @Test
    fun runtimeTrialNeverClaimsQualificationAndDoesNotActivateOtherPlatforms() {
        val profile = MotionOutputProfile.allNative.first()
        val trial = MotionLocalEncoderCapability(
            MotionExportPlatformTarget.IOS, qualifiedTarget = false, clearanceGranted = false,
            encoderAvailable = true, supportedProfiles = listOf(profile), ownerRuntimeTrial = true,
        )
        assertFalse(trial.qualifiedTarget)
        assertFalse(trial.clearanceGranted)
        assertTrue(trial.supportsProfile(profile))
        assertFalse(trial.copy(ownerRuntimeTrial = false).canEncode)
        assertFalse(trial.copy(encoderAvailable = false).canEncode)
        assertFalse(trial.copy(supportedProfiles = emptyList()).canEncode)
        assertFalse(trial.copy(platform = MotionExportPlatformTarget.ANDROID).canEncode)
        assertFalse(trial.copy(platform = MotionExportPlatformTarget.WEB).canEncode)
        assertFalse(trial.copy(platform = MotionExportPlatformTarget.DESKTOP).canEncode)
    }
}
