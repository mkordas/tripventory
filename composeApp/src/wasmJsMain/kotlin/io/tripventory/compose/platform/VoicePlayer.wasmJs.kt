package io.tripventory.compose.platform

internal actual fun createPlatformVoicePlayer(): VoicePlayer = WebVoicePlayer()

private external interface PlayingAudio : JsAny

private class WebVoicePlayer : VoicePlayer {
    private var playing: PlayingAudio? = null

    override fun play(mimeType: String, base64: String, onEnd: (Boolean) -> Unit) {
        stop()
        playing = startAudio(mimeType, base64) { heard -> playing = null; onEnd(heard) }
    }

    override fun stop() {
        playing?.let(::stopAudio)
        playing = null
    }
}

// A blob address works under a policy that blocks data addresses for media, and it is revoked as soon as the segment ends.
private fun startAudio(mimeType: String, base64: String, onEnd: (Boolean) -> Unit): PlayingAudio = js("""(() => {
    const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
    const url = URL.createObjectURL(new Blob([bytes], { type: mimeType }));
    const audio = new Audio(url);
    const handle = { audio, url, ended: false };
    const end = (heard) => { if (handle.ended) return; handle.ended = true; URL.revokeObjectURL(url); onEnd(heard); };
    audio.onended = () => end(true);
    audio.onerror = () => end(false);
    audio.play().catch(() => end(false));
    return handle;
})()""")

private fun stopAudio(handle: PlayingAudio): Unit = js("""{
    if (!handle.ended) { handle.ended = true; handle.audio.pause(); URL.revokeObjectURL(handle.url); }
}""")
