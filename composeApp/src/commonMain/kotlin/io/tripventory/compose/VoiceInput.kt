package io.tripventory.compose

/** A short spoken clip as base64 [mimeType] audio (`audio/wav`), used once for travel-text parsing and never stored. */
data class VoiceClip(val mimeType: String, val base64: String)

/** True where the platform can record a short clip (web, plus Android and iOS devices that have a microphone). */
expect fun platformVoiceInputSupported(): Boolean

/** Asks for the microphone and starts recording; [onStarted] gets false when it is denied or missing. */
expect fun platformStartVoiceInput(onStarted: (Boolean) -> Unit)

/** Stops recording and returns the clip (null when nothing usable was recorded). */
expect fun platformStopVoiceInput(onClip: (VoiceClip?) -> Unit)
