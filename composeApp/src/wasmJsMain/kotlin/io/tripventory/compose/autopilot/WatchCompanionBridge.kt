package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCompanionState

actual object WatchCompanionBridge {
    actual val wearOsModuleEnabled: Boolean = false
    actual val garminSdkEnabled: Boolean = false
    actual fun publishState(state: WatchCompanionState) = Unit
    actual fun setCommandListener(listener: ((WatchCommandEnvelope) -> Unit)?) = Unit
}
