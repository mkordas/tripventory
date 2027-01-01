package io.tripventory.compose.platform

/** Plays one recorded segment at a time from memory. Nothing is written to shared storage or sent anywhere. */
internal interface VoicePlayer {
    /** [onEnd] gets true after the whole segment was heard and false when it cannot be played. It is not called after [stop]. */
    fun play(mimeType: String, base64: String, onEnd: (Boolean) -> Unit)
    fun stop()
}

internal expect fun createPlatformVoicePlayer(): VoicePlayer
