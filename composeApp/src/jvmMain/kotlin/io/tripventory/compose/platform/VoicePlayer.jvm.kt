package io.tripventory.compose.platform

internal actual fun createPlatformVoicePlayer(): VoicePlayer = object : VoicePlayer {
    override fun play(mimeType: String, base64: String, onEnd: (Boolean) -> Unit) = onEnd(false)
    override fun stop() = Unit
}
