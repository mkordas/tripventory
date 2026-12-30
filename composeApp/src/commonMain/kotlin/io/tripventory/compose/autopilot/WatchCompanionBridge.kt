package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCompanionState

/**
 * Phone-side watch companion transport bridge (AP16).
 * Wear OS Gradle module and Garmin Connect IQ SDK require separate owner decisions;
 * this bridge provides the verified phone-side contract ready for future native transport wiring.
 */
expect object WatchCompanionBridge {
    val wearOsModuleEnabled: Boolean
    val garminSdkEnabled: Boolean
    fun publishState(state: WatchCompanionState)
    fun setCommandListener(listener: ((WatchCommandEnvelope) -> Unit)?)
}
