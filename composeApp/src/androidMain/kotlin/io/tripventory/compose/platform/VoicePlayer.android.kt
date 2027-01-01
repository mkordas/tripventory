package io.tripventory.compose.platform

import android.media.MediaDataSource
import android.media.MediaPlayer
import android.util.Base64

internal actual fun createPlatformVoicePlayer(): VoicePlayer = AndroidVoicePlayer()

private class AndroidVoicePlayer : VoicePlayer {
    private var player: MediaPlayer? = null

    override fun play(mimeType: String, base64: String, onEnd: (Boolean) -> Unit) {
        stop()
        val next = MediaPlayer()
        player = next
        fun end(heard: Boolean) { if (player === next) { stop(); onEnd(heard) } }
        runCatching {
            next.setDataSource(Recording(Base64.decode(base64, Base64.DEFAULT)))
            next.setOnPreparedListener { it.start() }
            next.setOnCompletionListener { end(true) }
            next.setOnErrorListener { _, _, _ -> end(false); true }
            next.prepareAsync()
        }.onFailure { end(false) }
    }

    override fun stop() {
        player?.release()
        player = null
    }
}

private class Recording(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize(): Long = bytes.size.toLong()
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= bytes.size) return -1
        val count = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
        return count
    }
    override fun close() = Unit
}
