package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCompanionState

actual object WatchCompanionBridge {
    actual val wearOsModuleEnabled: Boolean = false
    actual val garminSdkEnabled: Boolean = false
    @Volatile var stateListener: ((WatchCompanionState) -> Unit)? = null
    @Volatile private var commandListener: ((WatchCommandEnvelope) -> Unit)? = null
    actual fun publishState(state: WatchCompanionState) { stateListener?.invoke(state) }
    actual fun setCommandListener(listener: ((WatchCommandEnvelope) -> Unit)?) { commandListener = listener }
    fun dispatchIncomingCommand(envelope: WatchCommandEnvelope) { commandListener?.invoke(envelope) }
}
