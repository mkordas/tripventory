package io.tripventory.compose.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.Foundation.NSData
import platform.Foundation.create
import platform.darwin.NSObject

internal actual fun createPlatformVoicePlayer(): VoicePlayer = IosVoicePlayer()

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class IosVoicePlayer : VoicePlayer {
    private var player: AVAudioPlayer? = null
    // The player holds its delegate weakly.
    private var ending: Ending? = null

    override fun play(mimeType: String, base64: String, onEnd: (Boolean) -> Unit) {
        stop()
        val data = NSData.create(base64EncodedString = base64, options = 0u)
        if (data == null) { onEnd(false); return }
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, error = null)
        val next = AVAudioPlayer(data = data, error = null)
        val delegate = Ending { heard -> if (player === next) { stop(); onEnd(heard) } }
        player = next
        ending = delegate
        next.delegate = delegate
        if (!next.play()) { stop(); onEnd(false) }
    }

    override fun stop() {
        player?.delegate = null
        player?.stop()
        player = null
        ending = null
    }
}

private class Ending(private val onEnd: (Boolean) -> Unit) : NSObject(), AVAudioPlayerDelegateProtocol {
    override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) = onEnd(successfully)
}
