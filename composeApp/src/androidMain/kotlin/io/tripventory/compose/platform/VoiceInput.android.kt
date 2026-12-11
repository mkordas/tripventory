package io.tripventory.compose

actual fun platformVoiceInputSupported(): Boolean = false

actual fun platformStartVoiceInput(onStarted: (Boolean) -> Unit) = onStarted(false)

actual fun platformStopVoiceInput(onClip: (VoiceClip?) -> Unit) = onClip(null)
